package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.digest;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultAdmission;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewClosure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.TrialFinished;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class RunOutcomes {
    private final OwnerScope owners;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final FeedbackModeQuery modes;
    private final ResultAdmission admission;
    private final ReviewClosure closure;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final RuntimeControls controls;
    private final RuntimePayments payments;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    JsonNode record(RunAuthority.Locked locked, JsonNode body) {
        RuntimeProtocol.event(body);
        var run = locked.run();
        long ws = run.getWorkspaceId();
        int position = RuntimeProtocol.positive(body, "position");
        var hash = digest(body);
        String previous = position <= run.getLastPosition()
                ? runs.digest(ws, run.getRunId(), position).orElse(null)
                : null;
        if (RuntimeProtocol.append(run.getLastPosition(), position, previous, hash)) {
            locked.active();
            Objects.requireNonNull(entityManager).persist(new RunEvent(ws, run.getRunId(), position, hash, body));
            if (text(body, "kind").equals("end")) {
                end(run, position);
                gaps(
                        locked.targets(),
                        RuntimeProtocol.gap(
                                text(body, "state"), body.path("reason").asString("")));
                seal(locked.review());
            } else {
                run.record(position, false, clock.instant());
                events.publishEvent(new RunUpdates.Change(ws, run.getRunId()));
            }
        }
        return object().put("position", position);
    }

    JsonNode close(RunAuthority.Locked locked, JsonNode body, RunJudgment evidence) {
        var target = locked.target(text(body, "target"));
        var hash = digest(body);
        var review = locked.review();
        if (!target.replay(hash)) {
            locked.active();
            var kind = text(body, "kind");
            UUID result = null;
            String reason = null;
            var stored = (ObjectNode) body.deepCopy();
            if (kind.equals("result") || kind.equals("checked")) {
                var assignment = locked.assignment(target);
                require(RunJudgment.covered(assignment, body), "invalid");
                if (kind.equals("result")) {
                    result = admit(locked, target, evidence, body.path("judgment"));
                    if (result != null) stored.remove("judgment");
                }
            } else reason = text(kind.equals("partial") ? body.at("/missing/0") : body, "reason");
            target.close(hash, stored, result, reason, clock.instant());
            events.publishEvent(new RunUpdates.Change(review.getWorkspaceId(), target.getRunId()));
        }
        if (review.getKind() == ReviewKind.TRIAL) {
            var response = object().put("kind", "trial");
            response.putObject("report").put("id", target.getId().toString()).put("digest", hash);
            return response;
        }
        var returned = (ObjectNode) body.deepCopy();
        var result = target.getResultId();
        require(result != null || !"result".equals(text(body, "kind")), "gone");
        if (result != null) returned.put("id", result.toString());
        return object().put("kind", "official").set("closure", returned);
    }

    private @Nullable UUID admit(
            RunAuthority.Locked locked, ReviewTarget target, RunJudgment evidence, JsonNode judgment) {
        var review = locked.review();
        long ws = review.getWorkspaceId();
        var candidate = evidence.candidate(target, locked.assignment(target), judgment);
        var practice = practices.lockAssignments(ws, review.getId()).stream()
                .filter(p -> p.getPracticeId() == target.getPracticeId())
                .findFirst()
                .orElseThrow();
        var item = items.lockAssignment(ws, review.getId(), target.getPracticeId(), target.getItemId())
                .orElseThrow();
        var now = clock.instant();
        if (review.getAdmittedAt() == null) review.setAdmittedAt(now);
        item.setAttemptedAt(now);
        if (review.getKind() == ReviewKind.TRIAL) {
            require(item.getState() == ReviewItemState.LISTED || item.getState() == ReviewItemState.TRIED, "stale");
            // The start of a test names no known problem.
            require(candidate.problems().stream().allMatch(problem -> problem.known() == null), "invalid");
            var report = review.getReport() == null
                    ? TrialReport.empty()
                    : json.treeToValue(Objects.requireNonNull(review.getReport()), TrialReport.class);
            review.setReport(json.valueToTree(report.with(candidate)));
            if (item.getState() == ReviewItemState.LISTED) item.tried();
            return null;
        }
        require(item.getState() == ReviewItemState.LISTED || item.getState() == ReviewItemState.JUDGED, "stale");
        if (practice.getSealedFeedbackMode() == null)
            practice.setSealedFeedbackMode(modes.effectiveModes(ws, List.of(target.getPracticeId()))
                    .getOrDefault(target.getPracticeId(), FeedbackMode.OFF));
        var workflow = locked.run().getVersion();
        var admitted = admission.admit(
                ws,
                review,
                new ResultAdmission.Closed(
                        candidate,
                        target.getId(),
                        target.getRunId(),
                        text(workflow, "workflow"),
                        Long.parseLong(text(workflow, "id")),
                        null,
                        CapturedTextProbe.NONE),
                now);
        var result = admitted.result();
        if (item.getState() == ReviewItemState.LISTED) item.judge();
        var person = ResultNotificationAccess.recipient(review, target.getPerson());
        if (person != null && admitted.lapsed() == null && practice.getSealedFeedbackMode() != FeedbackMode.OFF) {
            if (review.getAudience() == ReviewAudience.BOARD) {
                var producer = reviews.findFeedbackProducer(ws, review.getId());
                if (producer.isEmpty()) require(reviews.pinBoardFeedback(ws, review.getId()) == 1, "stale");
                else require(producer.get().equals("BOARD"), "denied");
            }
            events.publishEvent(new ResultAccepted(ws, review.getId(), result.getId(), person));
        }
        return result.getId();
    }

    @EventListener
    public void canceled(ReviewCancellationRequested event) {
        var review = reviews.lockByIdAndWorkspaceId(event.reviewId(), event.workspaceId())
                .orElseThrow();
        stop(review, event.reason());
    }

    void stop(Review review, ReviewStopReason reason) {
        long workspace = review.getWorkspaceId();
        owners.ofWorkspaceJob(workspace);
        if (review.getRuntimePin() != null) controls.request(review, false);
        for (var run : runs.findByWorkspaceIdAndReviewId(workspace, review.getId()))
            if (run.getEndedAt() == null) end(run, run.getLastPosition());
        String gap = switch (reason) {
            case REPLACED, SOURCES_MOVED -> "SUPERSEDED";
            case STALE_ROLLOUT_REVISION -> "INELIGIBLE";
            default -> "STOPPED";
        };
        gaps(targets.findByWorkspaceIdAndReviewIdOrderById(workspace, review.getId()), gap);
    }

    /** Only an absent, unacknowledged run can start again. Never issue a second purchase to repair a lost run. */
    boolean reconcile(RunAuthority.Locked locked, String state) {
        var run = locked.run();
        if (run.getEndedAt() != null) return true;
        if ("absent".equals(state) && run.getStartAckAt() == null) return false;
        switch (state) {
            case "queued", "running", "waiting" -> run.acknowledge(clock.instant());
            default -> {
                String reason = "absent".equals(state) ? "UNAVAILABLE" : RuntimeProtocol.gap(state, "");
                end(run, run.getLastPosition());
                gaps(locked.targets(), reason);
                seal(locked.review());
            }
        }
        return true;
    }

    void fail(long workspace, UUID runId, String reason) {
        var reviewId = runs.review(workspace, runId).orElseThrow();
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspace).orElseThrow();
        var run = runs.findByWorkspaceIdAndRunId(workspace, runId).orElseThrow();
        if (run.getEndedAt() != null) return;
        if ("WITHHELD".equals(reason)) {
            if (review.getRuntimePin() != null) controls.stop(review, run);
        } else if (run.getStartAckAt() != null) return;
        end(run, run.getLastPosition());
        gaps(
                targets.findByWorkspaceIdAndReviewIdOrderById(workspace, reviewId).stream()
                        .filter(t -> t.getRunId().equals(runId))
                        .toList(),
                reason);
        seal(review);
    }

    private void end(ReviewRun run, long position) {
        run.record(position, true, clock.instant());
        events.publishEvent(new RunUpdates.Change(run.getWorkspaceId(), run.getRunId()));
        payments.stopWaiting(run.getWorkspaceId(), run.getRunId());
    }

    private void gaps(List<ReviewTarget> selected, String reason) {
        for (var target : selected) {
            if (target.getClosedAt() != null) continue;
            var body = object().put("kind", "unchecked")
                    .put("target", target.getId().toString())
                    .put("reason", reason);
            var coverage = body.putArray("coverage").addObject().put("step", "end");
            for (var key : List.of("receipts", "read", "presented", "omitted")) coverage.putArray(key);
            target.close(digest(body), body, null, reason, clock.instant());
        }
    }

    private void seal(Review review) {
        long ws = review.getWorkspaceId();
        UUID id = review.getId();
        if (review.getStatus().isTerminal()
                || runs.findByWorkspaceIdAndReviewId(ws, id).stream().anyMatch(r -> r.getEndedAt() == null)) return;
        var all = targets.findByWorkspaceIdAndReviewIdOrderById(ws, id);
        require(all.stream().allMatch(t -> t.getClosedAt() != null), "outOfOrder");
        boolean partial = all.stream().anyMatch(t -> t.getReason() != null);
        for (var item : items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(ws, id)) {
            if (item.getState() == ReviewItemState.WITHHELD) partial = true;
            if (item.getState() == ReviewItemState.LISTED) {
                var reasons = all.stream()
                        .filter(t -> t.getPracticeId() == item.getPracticeId() && t.getItemId() == item.getItemId())
                        .map(ReviewTarget::getReason)
                        .distinct()
                        .toList();
                String reason = switch (reasons.size()) {
                    case 0 -> "NO_RESULT";
                    case 1 -> Objects.requireNonNullElse(reasons.getFirst(), "CHECKED");
                    default -> "INCOMPLETE";
                };
                if (reasons.isEmpty()) partial = true;
                item.withhold(reason);
                item.setAttemptedAt(clock.instant());
            }
        }
        closure.finish(
                review,
                partial ? ReviewStatus.PARTIAL : ReviewStatus.COMPLETE,
                partial ? ReviewStopReason.EXECUTION_INCOMPLETE : null,
                clock.instant());
        var account = review.getRequestedById();
        if (review.isSavedTrial() && account != null && review.getChecks().has("experiment"))
            events.publishEvent(new TrialFinished(
                    ws,
                    account,
                    id,
                    review.getChecks().at("/experiment/workflow").asString()));
    }
}
