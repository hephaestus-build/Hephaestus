package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The decision made when a composition run is claimed, shared by every gateway replica. */
@Component
@ConditionalOnAgentRuntime
public class ReviewCompositionClaim {
    private static final String FIELD = "compositionClaim";
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final ClusterLock locks;

    public ReviewCompositionClaim(
            ReviewJobRepository jobs,
            AgentRuns runs,
            TransactionTemplate transactions,
            ObjectMapper mapper,
            ClusterLock locks) {
        this.jobs = jobs;
        this.runs = runs;
        this.transactions = transactions;
        this.mapper = mapper;
        this.locks = locks;
    }

    /** The claim decision has no credential or captured input. */
    public record Decision(
            Instant started,
            @Nullable CompositionStop withholdOnly,
            boolean withheld,
            @Nullable CompositionStop handedOn) {
        public Decision {
            Objects.requireNonNull(started);
        }
    }

    /** Serializes withholding across replicas; a completed close is not repeated by later requests. */
    public Decision withholdOnce(SandboxRun run, ReviewJob job, Supplier<@Nullable CompositionStop> withhold) {
        return exclusive(run, () -> {
            var current = jobs.findByRunIdAndWorkspaceId(
                            run.fence().runId(), run.fence().workspaceId())
                    .filter(found -> found.getId().equals(job.getId()))
                    .orElseThrow(() -> new StaleRunException(run.fence()));
            var snapshot = require(run, current);
            if (snapshot.withheld()) return snapshot;
            var closed = new Decision(snapshot.started(), snapshot.withholdOnly(), true, withhold.get());
            save(run, current, closed);
            return closed;
        });
    }

    /** Serializes withholding for this composition lease without holding a database transaction over file reads. */
    private <T> T exclusive(SandboxRun run, Supplier<T> work) {
        try {
            return locks.call(
                            "review-composition/" + run.fence().runId() + "/"
                                    + run.fence().epoch(),
                            Duration.ZERO,
                            work)
                    .orElseThrow(() -> unavailable(null));
        } catch (ClusterLock.UnavailableException unavailable) {
            throw unavailable(unavailable);
        }
    }

    private static ErrorResponseException unavailable(@Nullable Throwable failure) {
        var response = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE, failure);
        response.setDetail("Review composition is temporarily unavailable");
        response.getHeaders().set("Retry-After", "1");
        return response;
    }

    public Optional<Decision> find(SandboxRun run, ReviewJob job) {
        if (job.getWorkspaceId() != run.fence().workspaceId()
                || !run.fence().runId().equals(job.getRunId())) return Optional.empty();
        var capture = job.getCapture();
        if (capture == null) return Optional.empty();
        return decision(run, capture.path(FIELD));
    }

    /** The run's job and its decision, read without the rest of the job's capture, as each sandbox request needs. */
    public Optional<Claimed> find(SandboxRun run) {
        return jobs.findCompositionClaimByRun(run.fence().runId(), run.fence().workspaceId())
                .flatMap(row -> {
                    String claim = row.claim();
                    return claim == null
                            ? Optional.empty()
                            : decision(run, mapper.readTree(claim)).map(found -> new Claimed(row.id(), found));
                });
    }

    /** @param jobId the job that the run composes */
    public record Claimed(UUID jobId, Decision decision) {}

    private Optional<Decision> decision(SandboxRun run, JsonNode stored) {
        if (!stored.path("runId").asString("").equals(run.fence().runId().toString())
                || stored.path("epoch").asInt(-1) != run.fence().epoch()) return Optional.empty();
        return Optional.of(mapper.treeToValue(stored.required("snapshot"), Decision.class));
    }

    public Decision require(SandboxRun run, ReviewJob job) {
        return find(run, job)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "The composition has no recorded claim decision"));
    }

    /** Joins the claim/start transaction when one exists; the run fence decides whether the descriptor is recorded. */
    public void save(SandboxRun run, ReviewJob job, Decision snapshot) {
        var stored = mapper.createObjectNode();
        stored.put("runId", run.fence().runId().toString());
        stored.put("epoch", run.fence().epoch());
        stored.set("snapshot", mapper.valueToTree(snapshot));
        transactions.executeWithoutResult(status -> {
            int changed = jobs.saveCompositionClaim(
                    job.getId(),
                    run.fence().workspaceId(),
                    run.fence().runId(),
                    ReviewRunKind.attempt(run.fence().epoch()),
                    mapper.writeValueAsString(stored));
            if (changed != 1) throw new StaleRunException(run.fence());
            // The job row first, then its run, as every writer of both takes them.
            runs.requireCurrent(run.fence());
        });
    }
}
