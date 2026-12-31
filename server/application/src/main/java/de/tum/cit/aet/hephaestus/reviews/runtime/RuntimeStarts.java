package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStopQuery;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeStarts {
    private static final Logger log = LoggerFactory.getLogger(RuntimeStarts.class);
    private final ReviewRunRepository runs;
    private final ReviewRepository reviews;
    private final RunAuthority authority;
    private final ReviewRequestTransactions transactions;
    private final RuntimePackages packages;
    private final ReviewStart starts;
    private final PinnedEvidence evidence;
    private final RuntimeClient client;
    private final RunOutcomes outcomes;
    private final KnownWork known;
    private final ReviewTermination termination;
    private final EmergencyStopQuery emergencyStop;
    private final Clock clock;
    private final JsonMapper json;

    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "runtime-review-starts", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Finds the workspaces with a review to start; each run is read and started in its own")
    public void dispatch() {
        for (long workspace : reviews.unfinishedReviewWorkspaces()) {
            // A stop that began and ended between two passes still ends what ran.
            emergencyStop.endedUntil().ifPresent(until -> stopRunning(workspace, until));
            if (emergencyStop.isStopped()) continue;
            for (var run : transactions.writeOfWorkspace(
                    workspace, () -> runs.pending(workspace, clock.instant().minusSeconds(60)))) {
                try {
                    start(workspace, run);
                } catch (RuntimeException unavailable) {
                    log.warn(
                            "Runtime start pending for run {} ({})",
                            run,
                            unavailable.getClass().getSimpleName());
                }
            }
        }
    }

    private void stopRunning(long workspace, Instant until) {
        for (var review : transactions.writeOfWorkspace(workspace, () -> reviews.runningSince(workspace, until))) {
            try {
                transactions.writeOfWorkspace(workspace, () -> {
                    termination.stopRunning(workspace, review);
                    return true;
                });
            } catch (RuntimeException failed) {
                log.atWarn()
                        .addKeyValue("event.name", "review.emergency_stop.pending")
                        .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspace)
                        .addKeyValue(StructuredLogKeys.REVIEW_ID, review)
                        .addKeyValue("error.type", failed.getClass().getName())
                        .log("A running review could not be stopped yet");
            }
        }
    }

    private record Request(
            RuntimeBinding binding,
            UUID review,
            long item,
            String revision,
            @Nullable JsonNode pin) {}

    void start(long workspace, UUID run) {
        // Commit the rotation before capture. A failed or paused batch must give the next batch a turn.
        if (!transactions.writeOfWorkspace(
                workspace,
                () -> transactions.maintenanceBarrierLifted()
                        && !emergencyStop.isStopped()
                        && runs.rotate(workspace, run, clock.instant()) == 1))
            return;
        Optional<Request> proposed;
        try {
            proposed = authority.held(workspace, run, held -> {
                held.active();
                var review = held.review();
                if (held.run().getVersion().has("blocked")) {
                    outcomes.fail(workspace, run, text(held.run().getVersion(), "blocked"));
                    return Optional.empty();
                }
                var stop = starts.endIfUnwanted(workspace, review.getId());
                if (stop != null) {
                    outcomes.stop(review, stop);
                    return Optional.empty();
                }
                return Optional.of(new Request(
                        held.binding(),
                        review.getId(),
                        review.getItemId(),
                        Objects.requireNonNull(review.getItemVersion()),
                        review.getRuntimePin()));
            });
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "WITHHELD");
            return;
        }
        if (proposed.isEmpty()) return;
        var request = proposed.orElseThrow();
        var binding = request.binding();
        // The pin commits before transport. A lost reply can hide a running or already completed workflow.
        if (request.pin() != null) {
            var status = client.status(workspace, run, binding.principal(), binding.generation(), binding.audience());
            require(status.path("ok").isBoolean() && status.path("ok").booleanValue(), "unavailable");
            if (reconcile(binding, status)) return;
        }
        JsonNode pin;
        try {
            pin = request.pin() != null
                    ? request.pin()
                    : evidence.pin(
                            binding.access("review", request.review()),
                            request.review(),
                            request.item(),
                            request.revision());
            require(
                    text(pin, "revision").equals(request.revision())
                            && text(pin, "work").equals(Long.toString(request.item())),
                    "stale");
            text(pin.path("manifest"), "digest");
            UUID.fromString(text(pin.path("manifest"), "id"));
        } catch (SecurityException denied) {
            fail(workspace, run, "WITHHELD");
            return;
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "denied".equals(refused.getMessage()) ? "WITHHELD" : "UNAVAILABLE");
            return;
        }
        Optional<JsonNode> body;
        try {
            body = authority.held(workspace, run, held -> {
                if (!transactions.maintenanceBarrierLifted() || emergencyStop.isStopped()) return Optional.empty();
                held.active();
                var review = held.review();
                require(
                        binding.equals(held.binding())
                                && review.getId().equals(request.review())
                                && review.getItemId() == request.item()
                                && request.revision().equals(review.getItemVersion()),
                        "stale");
                if (held.run().getStartAckAt() != null) return Optional.empty();
                if (review.getRuntimePin() == null) {
                    review.setRuntimeManifestId(UUID.fromString(text(pin.path("manifest"), "id")));
                    review.setRuntimePin(pin);
                }
                require(
                        evidence.permits(
                                held.access(), review.getId(), run, Objects.requireNonNull(review.getRuntimePin())),
                        "denied");
                require(review.start(clock.instant()), "stale");
                return Optional.of(body(held, Objects.requireNonNull(review.getRuntimePin())));
            });
        } catch (IllegalArgumentException refused) {
            fail(workspace, run, "WITHHELD");
            return;
        }
        if (body.isEmpty()) return;
        var reply = client.start(
                workspace,
                binding.owner(),
                binding.principal(),
                binding.generation(),
                binding.audience(),
                body.orElseThrow());
        if (reply.path("ok").isBoolean() && !reply.path("ok").booleanValue()) {
            fail(workspace, run, "WORKFLOW_FAILED");
            return;
        }
        require(reply.path("ok").isBoolean() && reconcile(binding, reply), "invalid");
    }

    private boolean reconcile(RuntimeBinding binding, JsonNode reply) {
        return authority.held(binding.workspace(), binding.run(), held -> {
            require(binding.equals(held.binding()), "denied");
            return outcomes.reconcile(held, text(reply.path("value"), "state"));
        });
    }

    private void fail(long workspace, UUID run, String reason) {
        transactions.writeOfWorkspace(workspace, () -> {
            outcomes.fail(workspace, run, reason);
            return true;
        });
    }

    JsonNode body(RunAuthority.Locked held, JsonNode pin) {
        var review = held.review();
        var run = held.run();
        var version = run.getVersion();
        var published = packages.published(review.getWorkspaceId(), Long.parseLong(text(version, "id")))
                .orElseThrow();
        require(published.version().equals(version), "stale");
        var body = object().put("review", review.getId().toString())
                .put("run", run.getRunId().toString());
        var cause = review.cause();
        // The time of the cause is the one that orders the reviews: when the event occurred, or when somebody asked.
        body.putObject("cause")
                .put("source", cause.source().wire())
                .put("id", cause.id())
                .put("at", review.getOrderedAt().toString())
                .put("root", cause.first());
        if (review.getQuestion() != null) {
            var question = body.putObject("question").put("words", review.getQuestion());
            var sources = review.getQuestionSources();
            question.set("sources", sources == null ? json.createArrayNode() : sources);
        }
        body.set("version", version);
        body.set("dependencies", run.getDependencies());
        body.set("pin", pin);
        body.putObject("roles")
                .put("id", run.getRunId().toString())
                .put("digest", RuntimeProtocol.digest(published.content().required("roles")));
        if (review.getKind() == ReviewKind.TRIAL) {
            body.put("mode", "trial");
            var spec = review.getChecks().path("experiment");
            var mode = spec.path("mode").asString("full");
            var trial = body.putObject("trial").put("mode", mode);
            trial.set("version", version);
            if (spec.hasNonNull("sessionId")) body.set("session", spec.path("sessionId"));
            if (mode.equals("full") || mode.equals("probe")) {
                trial.set("pin", pin);
                if (mode.equals("probe")) {
                    var probe = spec.required("probe");
                    for (var field : List.of("source", "roles", "nodes")) trial.set(field, probe.required(field));
                } else if (review.getSavedCaseId() != null)
                    trial.put("caseId", String.valueOf(review.getSavedCaseId()));
            } else {
                for (var field : List.of("sourceRun", "path", "originalOutput")) trial.set(field, spec.required(field));
            }
        } else body.put("mode", "official");
        var list = body.putArray("targets");
        var wires = new HashMap<UUID, ObjectNode>();
        for (var target : held.targets()) {
            var assignment = held.assignment(target);
            var practice = assignment.practice();
            var wire = list.addObject().put("id", target.getId().toString());
            wires.put(target.getId(), wire);
            var about = wire.putObject("about");
            if (target.getPerson() == null) about.put("kind", "work");
            else
                about.put("kind", "account")
                        .put("id", String.valueOf(target.getPerson()))
                        .put("role", Objects.requireNonNull(practice.about()).name());
            var definition = wire.putObject("practice");
            var extensions = practice.definition().reads().extensions();
            if (extensions != null) definition.set("extensions", json.valueToTree(extensions));
            definition
                    .put("key", assignment.practiceSlug())
                    .put("version", Long.toString(target.getPracticeVersionId()))
                    .put("name", practice.name())
                    .put("text", practice.criteria())
                    .put("whatCountsHere", String.join("\n", practice.limits()))
                    .set("required", json.valueToTree(outcomes.required(practice)));
            // A test compares versions on one pin, so nothing from before may change its answer.
            if (review.getKind() == ReviewKind.TRIAL) wire.putArray("problems");
        }
        if (review.getKind() != ReviewKind.TRIAL)
            known.tell(run, held.targets(), target -> Objects.requireNonNull(wires.get(target.getId())));
        return body;
    }
}
