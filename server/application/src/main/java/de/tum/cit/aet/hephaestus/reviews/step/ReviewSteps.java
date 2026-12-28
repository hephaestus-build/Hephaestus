package de.tum.cit.aet.hephaestus.reviews.step;

import static de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits.STANDARD;

import com.fasterxml.jackson.annotation.JsonInclude;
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
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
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
            String input,
            @Nullable UUID parent,
            ReviewStepKind kind,
            @Nullable String phase,
            @Nullable String branch,
            @Nullable String label,
            @Nullable String practice,
            @Nullable Model model,
            @Nullable Effort effort,
            @Nullable JsonNode asked) {}

    record Begun(UUID id, @Nullable Answer answer) {}

    record Answer(
            JsonNode value,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> searched,
            long tokens) {}

    record Finish(@Nullable FailureReason reason, ObjectNode content) {}

    Begun begin(AgentRunFence fence, Begin call) {
        var interrupted = new ArrayList<String>(1);
        var begun = held(fence, job -> {
            long workspace = fence.workspaceId();
            var claim = new Claim(job.getId(), fence.runId(), fence.epoch());
            steps.lockJournal(workspace, job.getId());
            var slug = call.practice();
            Long practice = slug == null ? null : practiceId(workspace, job.getReviewId(), slug);
            var parent = call.parent();
            Long enclosingPractice = null;
            if (parent == null) {
                if (call.kind() != ReviewStepKind.WORKFLOW) throw refused("An agent needs a parent workflow.");
            } else {
                enclosingPractice = steps.parent(workspace, claim, job.getEvidenceCopyId(), parent)
                        .orElseThrow(() -> refused("The parent workflow is closed or unknown."))
                        .getPracticeId();
                if (enclosingPractice != null && !enclosingPractice.equals(practice))
                    throw refused("The call must use the parent workflow's practice.");
            }
            requirePhase(job, call, enclosingPractice);
            String model = call.model() == null ? null : call.model().name();
            String effort = call.effort() == null ? null : call.effort().name();
            var found = steps.lockByKey(workspace, job.getId(), job.getEvidenceCopyId(), call.key())
                    .orElse(null);
            if (found != null) {
                if (!Objects.equals(found.getParentId(), parent)
                        || !found.getInput().equals(call.input())
                        || !found.getKind().equals(call.kind().name())
                        || !Objects.equals(found.getPracticeId(), practice)
                        || !Objects.equals(found.getModel(), model)
                        || !Objects.equals(found.getEffort(), effort))
                    throw refused("The call key belongs to a different call.");
                var content = content(found);
                boolean current = fence.runId().equals(found.getRunId()) && fence.epoch() == found.getLeaseEpoch();
                if (model != null && State.SUCCEEDED.name().equals(found.getStatus())) {
                    var answer = answer(content);
                    if (answer != null) {
                        if (!current) steps.claimReuse(workspace, claim, found.getId());
                        return new Begun(found.getId(), answer);
                    }
                }
                if (current) return new Begun(found.getId(), null);
                if (State.RUNNING.name().equals(found.getStatus()))
                    interrupted.add(call.kind().name());
            } else if (model != null
                    && practice != null
                    && steps.countAgents(workspace, job.getId(), practice) >= STANDARD.calls()) {
                throw refused(FailureReason.LIMIT.name());
            }
            var text = json.createObjectNode();
            if (call.label() != null) text.put("label", ReviewStepContent.masked(call.label()));
            if (call.asked() != null) text.set("asked", call.asked());
            UUID id = found == null ? UUID.randomUUID() : found.getId();
            if (steps.ask(workspace, claim, job.getEvidenceCopyId(), id, call, practice, json.writeValueAsString(text))
                    == 0) throw refused("The call key belongs to a different call.");
            return new Begun(id, null);
        });
        interrupted.forEach(kind -> measuredEnd(kind, "interrupted", null));
        return begun;
    }

    private void requirePhase(OpenJob job, Begin call, @Nullable Long enclosingPractice) {
        String phase = call.phase();
        if (phase == null) return;
        String stored = job.getMeta();
        if (stored != null && phase.equals(ReviewStepContent.masked(phase))) {
            var meta = json.readTree(stored);
            String practice = call.practice();
            boolean known = (enclosingPractice == null && namesPhase(meta.path("review"), phase))
                    || (practice != null
                            && meta.properties().stream()
                                    .filter(entry -> entry.getKey().equals("default")
                                            || entry.getKey().equals(practice)
                                            || entry.getKey().startsWith(practice + "/")
                                            || (practice.equals("default")
                                                    && entry.getKey().startsWith("practice-")))
                                    .anyMatch(entry -> namesPhase(entry.getValue(), phase)));
            if (known) return;
        }
        throw refused("Choose a phase from the frozen workflow.");
    }

    private static boolean namesPhase(JsonNode meta, String title) {
        return meta.path("phases")
                .valueStream()
                .anyMatch(phase -> title.equals(phase.path("title").asString(null)));
    }

    void start(AgentRunFence fence, UUID id) {
        held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getId());
            var row = lock(fence, job, id);
            var content = content(row);
            boolean replay = content.path("rechecking").asBoolean();
            if (!replay && (!State.RUNNING.name().equals(row.getStatus()) || row.getStartedAt() != null)) return true;
            if (replay)
                content.remove(List.of(
                        "answer",
                        "failure",
                        "refused",
                        "searched",
                        "rechecking",
                        "tokens",
                        "did",
                        "read",
                        "places",
                        "refusedAnswers"));
            steps.started(
                    fence.workspaceId(),
                    new Claim(job.getId(), fence.runId(), fence.epoch()),
                    id,
                    json.writeValueAsString(content));
            return true;
        });
    }

    private record Ended(ReviewStepKind kind, @Nullable Answer answer, boolean changed) {}

    @Nullable
    Answer end(AgentRunFence fence, UUID id, Finish end) {
        var ended = held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getId());
            var row = lock(fence, job, id);
            var kind = ReviewStepKind.valueOf(row.getKind());
            var content = content(row);
            var update = end.content();
            if (!State.RUNNING.name().equals(row.getStatus())) {
                if (update.properties().stream()
                        .allMatch(field -> field.getValue().equals(content.get(field.getKey()))))
                    return new Ended(kind, answer(content), false);
                throw refused("The call already ended with a different value.");
            }
            if (row.getStartedAt() == null && end.reason() == null)
                throw refused("The call must start before it can answer.");
            var state = end.reason() == null ? State.SUCCEEDED : State.FAILED;
            update.properties().forEach(field -> content.set(field.getKey(), field.getValue()));
            steps.end(
                    fence.workspaceId(),
                    id,
                    state.name(),
                    end.reason() == null ? null : end.reason().name(),
                    json.writeValueAsString(content));
            return new Ended(kind, answer(content(lock(fence, job, id))), true);
        });
        if (ended.changed())
            measuredEnd(ended.kind().name(), end.reason() == null ? "succeeded" : "failed", end.reason());
        return ended.answer();
    }

    private static @Nullable Answer answer(JsonNode content) {
        var value = content.get("answer");
        return value == null
                ? null
                : new Answer(
                        value,
                        content.path("searched")
                                .valueStream()
                                .map(JsonNode::asString)
                                .toList(),
                        content.path("tokens").asLong(0));
    }

    void log(AgentRunFence fence, UUID id, JsonNode lines) {
        held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getId());
            var row = lock(fence, job, id);
            if (row.getModel() != null) throw refused("Only a workflow can write a log.");
            var content = content(row);
            var previous = content.path("log");
            for (int i = 0; i < Math.min(previous.size(), lines.size()); i++) {
                if (!previous.path(i).equals(lines.path(i))) throw refused("The log must keep its earlier lines.");
            }
            if (lines.size() > previous.size()) {
                content.set("log", lines);
                steps.log(fence.workspaceId(), id, json.writeValueAsString(content));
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
