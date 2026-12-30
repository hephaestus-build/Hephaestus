package de.tum.cit.aet.hephaestus.reviews.step;

import static de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits.STANDARD;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy.BoardSwitchUnreadable;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Asked;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.CallRow;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Claim;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.OpenJob;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
import tools.jackson.databind.node.BooleanNode;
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
    private final Removals removals;
    private final AttemptCopyReceipts receipts;
    private final PrivateFeedbackCalls privateCalls;
    private final Practices practices;
    private final JsonMapper json;
    private final MeterRegistry meters;
    private final TransactionTemplate writes;

    ReviewSteps(
            ReviewStepRepository steps,
            AgentRuns runs,
            AgentRunAuthority authority,
            ReviewPermission permission,
            OwnerScope owners,
            Removals removals,
            AttemptCopyReceipts receipts,
            PrivateFeedbackCalls privateCalls,
            Practices practices,
            JsonMapper json,
            MeterRegistry meters,
            PlatformTransactionManager manager) {
        this.steps = steps;
        this.runs = runs;
        this.authority = authority;
        this.permission = permission;
        this.owners = owners;
        this.removals = removals;
        this.receipts = receipts;
        this.privateCalls = privateCalls;
        this.practices = practices;
        this.json = json;
        this.meters = meters;
        writes = new TransactionTemplate(manager);
        writes.setTimeout(5);
        // Before its first end, a series must exist, so that the alert rules see that end as an increase.
        for (var kind : ReviewStepKind.values()) {
            ended(kind.name(), "succeeded", null);
            ended(kind.name(), "interrupted", null);
            for (var reason : FailureReason.values()) ended(kind.name(), "failed", reason);
        }
    }

    record Begin(
            String key,
            @Nullable UUID parent,
            ReviewStepKind kind,
            @Nullable String phase,
            @Nullable String label,
            @Nullable Model model,
            @Nullable Effort effort,
            JsonNode asked) {
        Begin forReader(UUID reader, JsonNode plan) {
            // The plan is read from JSONB, which keeps the object keys in a stable order.
            var bound = new CanonicalDigest()
                    .add(key)
                    .add(reader.toString())
                    .add(plan.toString())
                    .hex();
            return new Begin(bound, parent, kind, phase, label, model, effort, asked);
        }
    }

    record Begun(UUID id, @Nullable Answer answer) {}

    record Answer(
            JsonNode value,
            long tokens,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            JsonNode facts,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            JsonNode did) {}

    record Finish(@Nullable FailureReason reason, ObjectNode content) {}

    Begun begin(AgentRunFence fence, Begin call) {
        return begin(fence, call, null);
    }

    Begun begin(AgentRunFence fence, Begin call, @Nullable UUID reader) {
        var interrupted = new ArrayList<String>(1);
        var begun = held(fence, job -> {
            long workspace = fence.workspaceId();
            var claim = new Claim(job.getId(), fence.runId(), fence.epoch());
            var plan = readerPlan(job, reader, call.asked());
            var journalCall = reader == null ? call : call.forReader(reader, Objects.requireNonNull(plan));
            if (plan != null) {
                long person = plan.path("person").asLong();
                requireRecipient(person);
                if (!privateCalls.holdEarlierResults(workspace, person, plan))
                    throw refused("The reader's earlier observations are no longer available.");
                var earlier = ReviewStepContent.earlierFeedback(plan.path("history"));
                if (!privateCalls.holdEarlierFeedback(workspace, earlier))
                    throw refused("The reader's earlier feedback is no longer available.");
            }
            steps.lockJournal(workspace, job.getReviewId());
            Long privateReader = plan != null && plan.path("place").asString().equals("PAGE")
                    ? plan.path("person").asLong()
                    : null;
            String key = journalCall.key();
            UUID id;
            while (true) {
                var found = steps.lockByKey(workspace, job.getId(), job.getEvidenceCopyId(), key)
                        .orElse(null);
                if (found == null) {
                    if (reader == null
                            ? steps.countCalls(workspace, job.getReviewId()) >= STANDARD.calls()
                            : steps.countFeedbackCalls(workspace, job.getId(), job.getEvidenceCopyId())
                                    >= AfterReview.MAX_READERS) throw refused(FailureReason.LIMIT.name());
                    id = UUID.randomUUID();
                    break;
                }
                id = found.getId();
                var stored = content(found);
                if (!Objects.equals(
                                stored.path("feedbackReaderId").asString(null),
                                reader == null ? null : reader.toString())
                        || !Objects.equals(stored.get("feedbackReader"), plan))
                    throw refused("Choose a call key for this reader and its input.");
                var answer = answer(stored);
                if (answer != null) return new Begun(id, answer);
                if (fence.runId().equals(found.getRunId()) && fence.epoch() == found.getLeaseEpoch())
                    return new Begun(id, null);
                if (State.FAILED.name().equals(found.getStatus())
                        && steps.explainsItem(workspace, job.getReviewId(), id)) {
                    // Keep the linked failure. Retries reuse its successor until an item links to that too.
                    key = CanonicalDigest.sha256Hex(key + ":" + id);
                    continue;
                }
                if (State.RUNNING.name().equals(found.getStatus())) interrupted.add(found.getKind());
                break;
            }
            var parent = call.parent();
            if (parent != null
                    && steps.parent(workspace, claim, job.getEvidenceCopyId(), parent)
                            .isEmpty()) throw refused("The parent workflow is closed or unknown.");
            requirePhase(job, call.phase());
            if (call.kind() == ReviewStepKind.WORKFLOW) {
                var slugs =
                        practices
                                .versions(workspace, steps.findPracticeVersions(workspace, job.getReviewId()))
                                .values()
                                .stream()
                                .map(VersionFacts::practiceSlug)
                                .collect(Collectors.toSet());
                if (call.asked().path("practices").valueStream().anyMatch(slug -> !slugs.contains(slug.asString())))
                    throw refused("Choose practices of this review.");
            }
            var text = json.createObjectNode();
            if (call.label() != null) text.put("label", ReviewStepContent.masked(call.label()));
            text.set("asked", call.asked());
            if (reader != null) {
                text.put("feedbackReaderId", reader.toString());
                text.set("feedbackReader", plan);
            }
            steps.ask(
                    workspace,
                    claim,
                    job.getEvidenceCopyId(),
                    new Asked(id, key, call, privateReader, reader, json.writeValueAsString(text)));
            return new Begun(id, null);
        });
        interrupted.forEach(kind -> ended(kind, "interrupted", null).increment());
        return begun;
    }

    private @Nullable JsonNode readerPlan(OpenJob job, @Nullable UUID reader, JsonNode asked) {
        if (reader == null) return null;
        var registered = job.getFeedbackReaders();
        if (registered == null) throw refused("Choose a reader of this review.");
        var readers = json.readTree(registered);
        if (!(readers.path(reader.toString()) instanceof ObjectNode plan))
            throw refused("Choose a reader of this review.");
        if (!plan.path("place").asString().equals(AfterReview.Place.PAGE.name())
                || !BooleanNode.TRUE.equals(asked.path("data").path("onWork"))) return plan;
        var work = AfterReview.readerId(job.getReviewId(), plan.path("person").asLong(), AfterReview.Place.WORK);
        var workHistory = readers.path(work.toString()).path("history");
        var history = json.createArrayNode();
        Stream.concat(plan.path("history").valueStream(), workHistory.valueStream())
                .distinct()
                .forEach(history::add);
        return json.createObjectNode().setAll(plan).set("history", history);
    }

    private void requireRecipient(AgentRunFence fence, OpenJob job, UUID stepId) {
        steps.feedbackPerson(fence.workspaceId(), new Claim(job.getId(), fence.runId(), fence.epoch()), stepId)
                .ifPresent(this::requireRecipient);
    }

    private void requireRecipient(long account) {
        // The permission hold already shares the copy fence with the admission and pass of an erasure.
        if (!removals.removedAccounts(Set.of(account)).isEmpty()) throw ended();
    }

    private void requirePhase(OpenJob job, @Nullable String phase) {
        if (phase == null) return;
        String stored = job.getMeta();
        if (stored != null
                && phase.equals(ReviewStepContent.masked(phase))
                && json.readTree(stored).valueStream().anyMatch(meta -> namesPhase(meta, phase))) return;
        throw refused("Choose a phase from the frozen workflow.");
    }

    private static boolean namesPhase(JsonNode meta, String title) {
        return meta.path("phases")
                .valueStream()
                .anyMatch(phase -> title.equals(phase.path("title").asString(null)));
    }

    void start(AgentRunFence fence, UUID id) {
        held(fence, job -> {
            requireRecipient(fence, job, id);
            steps.lockJournal(fence.workspaceId(), job.getReviewId());
            var row = lock(fence, job, id);
            requireContent(row);
            if (State.RUNNING.name().equals(row.getStatus()) && row.getStartedAt() == null)
                steps.started(fence.workspaceId(), new Claim(job.getId(), fence.runId(), fence.epoch()), id);
            return true;
        });
    }

    private record Ended(ReviewStepKind kind, @Nullable Answer answer, boolean changed) {}

    @Nullable
    Answer end(AgentRunFence fence, UUID id, Finish end) {
        var ended = held(fence, job -> {
            requireRecipient(fence, job, id);
            steps.lockJournal(fence.workspaceId(), job.getReviewId());
            var row = lock(fence, job, id);
            var kind = ReviewStepKind.valueOf(row.getKind());
            var content = content(row);
            var update = end.content();
            var value = update.get("answer");
            if (value != null) {
                var places = json.createArrayNode();
                ReviewStepContent.linkPlaces(value, id, kind, places);
                update.set("places", places);
            }
            if (!State.RUNNING.name().equals(row.getStatus())) {
                if (steps.sameEnd(fence.workspaceId(), id, json.writeValueAsString(update)))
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
            ended(ended.kind().name(), end.reason() == null ? "succeeded" : "failed", end.reason())
                    .increment();
        return ended.answer();
    }

    private static @Nullable Answer answer(JsonNode content) {
        var value = content.get("answer");
        return value == null
                ? null
                : new Answer(value, content.path("tokens").asLong(0), content.get("facts"), content.get("did"));
    }

    void log(AgentRunFence fence, UUID id, JsonNode lines) {
        held(fence, job -> {
            steps.lockJournal(fence.workspaceId(), job.getReviewId());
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
                steps.log(fence.workspaceId(), id, json.writeValueAsString(content));
            }
            return true;
        });
    }

    private Counter ended(String kind, String state, @Nullable FailureReason reason) {
        return meters.counter(
                PracticeMetrics.REVIEW_STEPS_ENDED,
                "kind",
                kind.toLowerCase(Locale.ROOT),
                "status",
                state,
                "reason",
                PracticeMetrics.constantLabel(reason == null ? null : reason.name()));
    }

    private CallRow lock(AgentRunFence fence, OpenJob job, UUID id) {
        return steps.lockById(
                        fence.workspaceId(), job.getId(), job.getEvidenceCopyId(), id, fence.runId(), fence.epoch())
                .orElseThrow(() -> refused("This attempt has no call with that id."));
    }

    private ObjectNode content(CallRow row) {
        return (ObjectNode) json.readTree(requireContent(row));
    }

    private static String requireContent(CallRow row) {
        String stored = row.getContent();
        if (stored != null) return stored;
        if (row.getReaderId() != null) throw refused("The earlier observations for this call are no longer available.");
        throw ended();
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
        } catch (TransientDataAccessException | TransactionTimedOutException | BoardSwitchUnreadable unread) {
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
