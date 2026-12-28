package de.tum.cit.aet.hephaestus.reviews.step;

import static de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits.STANDARD;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy.TeamAiRuleUnreadable;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.CallRow;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Claim;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.OpenJob;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Writes with the run held first, then the permission and copy holds, then the journal. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
class ReviewSteps {
    private static final long JOURNAL_BYTES = 16L * 1024 * 1024;

    private final ReviewStepRepository steps;
    private final AgentRuns runs;
    private final AgentRunAuthority authority;
    private final ReviewPermission permission;
    private final OwnerScope owners;
    private final AttemptCopyReceipts receipts;
    private final PracticeVersions practices;
    private final JsonMapper json;
    private final MeterRegistry meters;
    private final TransactionTemplate writes;

    ReviewSteps(
            ReviewStepRepository steps,
            AgentRuns runs,
            AgentRunAuthority authority,
            ReviewPermission permission,
            OwnerScope owners,
            AttemptCopyReceipts receipts,
            PracticeVersions practices,
            JsonMapper json,
            MeterRegistry meters,
            PlatformTransactionManager manager) {
        this.steps = steps;
        this.runs = runs;
        this.authority = authority;
        this.permission = permission;
        this.owners = owners;
        this.receipts = receipts;
        this.practices = practices;
        this.json = json;
        this.meters = meters;
        writes = new TransactionTemplate(manager);
        writes.setTimeout(5);
    }

    record Begin(
            String key,
            @Nullable UUID parent,
            ReviewStepKind kind,
            @Nullable String phase,
            @Nullable String label,
            @Nullable String practice,
            @Nullable Model model) {}

    record Begun(UUID id, @Nullable Answer answer) {}

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    record Answer(JsonNode value, List<String> searched) {}

    record Finish(@Nullable FailureReason reason, ObjectNode content) {}

    Begun begin(AgentRunFence fence, Begin call) {
        var interrupted = new ArrayList<String>(1);
        var begun = held(fence, job -> {
            long workspace = fence.workspaceId();
            var claim = new Claim(job.getId(), fence.runId(), fence.epoch());
            steps.lockJournal(workspace, job.getId());
            Long practice = call.practice() == null ? null : practiceId(workspace, job.getReviewId(), call.practice());
            var parent = call.parent();
            if (parent == null) {
                if (call.kind() != ReviewStepKind.WORKFLOW) throw refused("An agent needs a parent workflow.");
            } else {
                var enclosing = steps.parent(workspace, claim, job.getEvidenceCopyId(), parent)
                        .orElseThrow(() -> refused("The parent workflow is closed or unknown."));
                if (enclosing.getPracticeId() != null
                        && !enclosing.getPracticeId().equals(practice))
                    throw refused("The call must use the parent workflow's practice.");
            }
            String model = call.model() == null ? null : call.model().name();
            var found = steps.lockByKey(workspace, job.getId(), job.getEvidenceCopyId(), call.key())
                    .orElse(null);
            if (found != null) {
                if (!Objects.equals(found.getParentId(), parent)
                        || !Objects.equals(found.getPracticeId(), practice)
                        || !Objects.equals(found.getModel(), model)
                        || !found.getKind().equals(call.kind().name()))
                    throw refused("The call key belongs to a different call.");
                var content = content(found);
                if (call.kind() == ReviewStepKind.AGENT
                        && State.SUCCEEDED.name().equals(found.getStatus())) {
                    var answer = content.get("answer");
                    if (answer != null) {
                        if (!fence.runId().equals(found.getRunId()) || fence.epoch() != found.getLeaseEpoch())
                            steps.claimReuse(workspace, claim, found.getId());
                        return new Begun(
                                found.getId(),
                                new Answer(
                                        answer,
                                        content.path("searched")
                                                .valueStream()
                                                .map(JsonNode::asString)
                                                .toList()));
                    }
                }
                if (fence.runId().equals(found.getRunId()) && fence.epoch() == found.getLeaseEpoch())
                    return new Begun(found.getId(), null);
                if (State.RUNNING.name().equals(found.getStatus())) interrupted.add(found.getKind());
            } else if (steps.countCalls(workspace, job.getId()) >= STANDARD.calls()) {
                throw refused(FailureReason.LIMIT.name());
            }
            if (call.kind() == ReviewStepKind.AGENT && steps.runningAgents(workspace, claim) >= STANDARD.agentsAtOnce())
                throw busy(null);
            var text = json.createObjectNode();
            if (call.label() != null) text.put("label", ReviewStepContent.masked(call.label()));
            if (call.phase() != null) text.put("phase", ReviewStepContent.masked(call.phase()));
            UUID id = found == null ? UUID.randomUUID() : found.getId();
            steps.start(
                    workspace,
                    claim,
                    job.getEvidenceCopyId(),
                    id,
                    call.key(),
                    parent,
                    call.kind().name(),
                    practice,
                    model,
                    bounded(workspace, job.getId(), id, text));
            return new Begun(id, null);
        });
        interrupted.forEach(kind -> measuredEnd(kind, "interrupted", null));
        return begun;
    }

    void end(AgentRunFence fence, UUID id, Finish end) {
        var kind = held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getId());
            var row = lock(fence, job, id);
            var content = content(row);
            var update = end.content();
            if (!State.RUNNING.name().equals(row.getStatus())) {
                if (update.properties().stream()
                        .allMatch(field -> field.getValue().equals(content.get(field.getKey()))))
                    return Optional.<String>empty();
                if (!content.path("rechecking").asBoolean())
                    throw refused("The call already ended with a different value.");
                content.remove(List.of("answer", "failure", "refused", "searched", "rechecking"));
            }
            var state = end.reason() == null ? State.SUCCEEDED : State.FAILED;
            update.properties().forEach(field -> content.set(field.getKey(), field.getValue()));
            steps.end(
                    fence.workspaceId(),
                    id,
                    state.name(),
                    end.reason() == null ? null : end.reason().name(),
                    bounded(fence.workspaceId(), job.getId(), id, content));
            return Optional.of(row.getKind());
        });
        kind.ifPresent(value -> measuredEnd(value, end.reason() == null ? "succeeded" : "failed", end.reason()));
    }

    void log(AgentRunFence fence, UUID id, JsonNode lines) {
        held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getId());
            var row = lock(fence, job, id);
            if (!ReviewStepKind.WORKFLOW.name().equals(row.getKind()))
                throw refused("Only a workflow can write a log.");
            var content = content(row);
            var previous = content.path("log");
            for (int i = 0; i < Math.min(previous.size(), lines.size()); i++) {
                if (!previous.path(i).equals(lines.path(i))) throw refused("The log must keep its earlier lines.");
            }
            if (lines.size() > previous.size()) {
                content.set("log", lines);
                steps.log(fence.workspaceId(), id, bounded(fence.workspaceId(), job.getId(), id, content));
            }
            return true;
        });
    }

    private void measuredEnd(String kind, String state, @Nullable FailureReason reason) {
        meters.counter(
                        PracticeMetrics.REVIEW_STEPS_ENDED,
                        "kind",
                        kind.toLowerCase(Locale.ROOT),
                        "status",
                        state,
                        "reason",
                        PracticeMetrics.constantLabel(reason == null ? null : reason.name()))
                .increment();
    }

    private String bounded(long workspaceId, UUID jobId, UUID id, ObjectNode content) {
        String text = json.writeValueAsString(content);
        if (steps.storedBytes(workspaceId, jobId, id) + ReviewStepContent.bytes(text) > JOURNAL_BYTES)
            throw refused(FailureReason.LIMIT.name());
        return text;
    }

    private CallRow lock(AgentRunFence fence, OpenJob job, UUID id) {
        return steps.lockById(
                        fence.workspaceId(), job.getId(), job.getEvidenceCopyId(), id, fence.runId(), fence.epoch())
                .orElseThrow(() -> refused("This attempt has no call with that id."));
    }

    private ObjectNode content(CallRow row) {
        String stored = row.getContent();
        if (stored == null) throw ended();
        return (ObjectNode) json.readTree(stored);
    }

    private long practiceId(long workspace, UUID review, String slug) {
        return practices.versions(workspace, steps.findPracticeVersions(workspace, review)).values().stream()
                .filter(version -> version.practiceSlug().equals(slug))
                .mapToLong(version -> version.practiceId())
                .findFirst()
                .orElseThrow(() -> refused("The review has no practice with that slug."));
    }

    private <T> T held(AgentRunFence fence, Function<OpenJob, T> write) {
        Optional<T> written;
        try {
            written = Objects.requireNonNull(writes.execute(status -> {
                runs.requireCurrent(fence);
                switch (permission.askHeld(new AgentRunRef(fence.runId(), fence.workspaceId()))) {
                    case May _ -> {}
                    case Later(var reason) when reason == WaitReason.BUSY -> throw busy(null);
                    default -> {
                        return Optional.empty();
                    }
                }
                owners.ofWorkspaceJob(fence.workspaceId());
                int attempt = ReviewRunKind.attempt(fence.epoch());
                var job = steps.findOpenJob(fence.workspaceId(), fence.runId(), attempt)
                        .orElseThrow(ReviewSteps::ended);
                if (receipts.writerRefusesAiHeld(job.getId(), fence.workspaceId(), attempt)) throw ended();
                return Optional.of(write.apply(job));
            }));
        } catch (TransientDataAccessException | TransactionTimedOutException | TeamAiRuleUnreadable unread) {
            throw busy(unread);
        }
        return written.orElseGet(() -> {
            authority.require(fence, AuthorityBoundary.CONTEXT_READ);
            throw busy(null);
        });
    }

    static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
    }

    private static ResponseStatusException ended() {
        return new ResponseStatusException(HttpStatus.CONFLICT, ProxyAttempt.ATTEMPT_ENDED);
    }

    private static ResponseStatusException busy(@Nullable Throwable cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CONTEXT_BUSY", cause);
    }
}
