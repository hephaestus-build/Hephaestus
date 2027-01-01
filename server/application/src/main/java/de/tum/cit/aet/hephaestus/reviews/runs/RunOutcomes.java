package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.digest;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.ai.usage.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.contract.ChecksAdmitted;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewClosure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.TrialFinished;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class RunOutcomes {
    private static final Logger log = LoggerFactory.getLogger(RunOutcomes.class);
    /** The end of a target about whose person nothing may be stored. */
    private static final String WITHHELD = "WITHHELD";

    private final OwnerScope owners;
    private final ReviewRunRepository runs;
    private final ReviewTargetRepository targets;
    private final ReviewRepository reviews;
    private final ReviewItemRepository items;
    private final ReviewClosure closure;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final RuntimeControls controls;
    private final RuntimePayments payments;
    private final RunAdmission checks;
    private final CriterionChecks answers;
    private final EmergencyStop stop;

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
                end(run, position, text(body, "state"));
                gaps(
                        locked.review(),
                        locked.targets(),
                        RuntimeProtocol.gap(
                                text(body, "state"), body.path("reason").asString("")));
                seal(locked.review());
            } else {
                run.record(position, null, clock.instant());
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
            UUID check = null;
            String reason = null;
            var stored = (ObjectNode) body.deepCopy();
            if (locked.withholds(target)) {
                reason = WITHHELD;
                stored = withoutCheck(target, reason);
            } else if (kind.equals("check") || kind.equals("checked")) {
                var assignment = locked.assignment(target);
                var unread = evidence.unread(assignment, body);
                if (!unread.isEmpty()) {
                    log.atInfo()
                            .addKeyValue("event.name", "runtime.close.unread")
                            .addKeyValue("runtime.sections", String.join(",", unread))
                            .log("Refused a check without a whole read of each section that the practice needs");
                    throw new IllegalArgumentException("invalid");
                }
                if (kind.equals("check")) {
                    check = checks.admit(locked, target, evidence, body.path("judgment"));
                    if (check != null) stored.remove("judgment");
                }
            } else reason = text(kind.equals("partial") ? body.at("/missing/0") : body, "reason");
            target.close(hash, stored, check, reason, clock.instant());
            if (check == null) tellWithoutCheck(review, target);
            if (reason != null) unchecked(target, reason);
            if (locked.targets().stream().filter(target::sameWork).allMatch(t -> t.getClosedAt() != null))
                items.lockAssignment(
                                review.getWorkspaceId(), review.getId(), target.getPracticeId(), target.getItemId())
                        .ifPresent(this::ended);
            events.publishEvent(new RunUpdates.Change(review.getWorkspaceId(), target.getRunId()));
        }
        if (review.getKind() == ReviewKind.TRIAL) {
            var response = object().put("kind", "trial");
            response.putObject("report").put("id", target.getId().toString()).put("digest", hash);
            return response;
        }
        var returned = (ObjectNode) body.deepCopy();
        var stored = target.getClosure();
        if (stored != null
                && WITHHELD.equals(target.getReason())
                && "unchecked".equals(stored.path("kind").asString())) {
            returned.retain("review", "run", "target");
            returned.put("kind", "unchecked").put("reason", WITHHELD);
            return object().put("kind", "official").set("closure", returned);
        }
        var check = target.getCheckId();
        require(check != null || !"check".equals(text(body, "kind")), "gone");
        if (check != null) returned.put("id", check.toString());
        return object().put("kind", "official").set("closure", returned);
    }

    /** Closes what an answer to criteria leaves open: each target carries only the access and consent of the run. */
    void answered(RunAuthority.Locked locked, String digest, Function<ReviewTarget, @Nullable String> gap) {
        var review = locked.review();
        for (var target : locked.targets()) {
            var reason = gap.apply(target);
            var body =
                    object().put("kind", "result").put("target", target.getId().toString());
            target.close(digest, body, null, reason, clock.instant());
            tellWithoutCheck(review, target);
            if (reason != null) unchecked(target, reason);
            items.lockAssignment(review.getWorkspaceId(), review.getId(), target.getPracticeId(), target.getItemId())
                    .ifPresent(item -> {
                        ended(item);
                        if (reason == null && item.getState() == ReviewItemState.LISTED) item.judge();
                    });
        }
        events.publishEvent(
                new RunUpdates.Change(review.getWorkspaceId(), locked.run().getRunId()));
    }

    /** The run missed a correction of work that changed too, so the next review answers with both. */
    void askAgain(Review review) {
        events.publishEvent(new MissedCorrections.Missed(
                review.getWorkspaceId(),
                review.getItemId(),
                review.getId(),
                review.cause().first()));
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
            if (run.getEndedAt() == null) end(run, run.getLastPosition(), "canceled");
        String gap = switch (reason) {
            case REPLACED, SOURCES_MOVED -> "SUPERSEDED";
            case STALE_ROLLOUT_REVISION -> "INELIGIBLE";
            default -> "STOPPED";
        };
        gaps(review, targets.findByWorkspaceIdAndReviewIdOrderById(workspace, review.getId()), gap);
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
                end(run, run.getLastPosition(), "absent".equals(state) ? "failed" : state);
                gaps(locked.review(), locked.targets(), reason);
                seal(locked.review());
            }
        }
        return true;
    }

    static final String START_UNCONFIRMED = "START_UNCONFIRMED";

    boolean fail(long workspace, UUID runId, String reason) {
        var reviewId = runs.review(workspace, runId).orElseThrow();
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspace).orElseThrow();
        var run = runs.findByWorkspaceIdAndRunId(workspace, runId).orElseThrow();
        if (run.getEndedAt() != null) return false;
        if (START_UNCONFIRMED.equals(reason) && !run.startRetriesExhausted()) return false;
        if (WITHHELD.equals(reason)) {
            if (review.getRuntimePin() != null) controls.stop(review, run);
        } else if (run.getStartAckAt() != null) return false;
        end(run, run.getLastPosition(), "failed");
        gaps(
                review,
                targets.findByWorkspaceIdAndReviewIdOrderById(workspace, reviewId).stream()
                        .filter(t -> t.getRunId().equals(runId))
                        .toList(),
                reason);
        seal(review);
        return true;
    }

    private void end(ReviewRun run, long position, String state) {
        run.record(position, state, clock.instant());
        events.publishEvent(new RunUpdates.Change(run.getWorkspaceId(), run.getRunId()));
        payments.stopWaiting(run.getWorkspaceId(), run.getRunId());
    }

    private void gaps(Review review, List<ReviewTarget> selected, String reason) {
        for (var target : selected) {
            if (target.getClosedAt() != null) continue;
            var body = withoutCheck(target, reason);
            target.close(digest(body), body, null, reason, clock.instant());
            tellWithoutCheck(review, target);
            unchecked(target, reason);
        }
        if (selected.isEmpty()) return;
        // Each caller gives every target of a run, and one run has all targets of a practice.
        items
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(review.getWorkspaceId(), review.getId())
                .stream()
                .filter(item -> item.getState() != ReviewItemState.WITHHELD)
                .filter(item -> selected.stream()
                        .anyMatch(t -> t.getPracticeId() == item.getPracticeId() && t.getItemId() == item.getItemId()))
                .forEach(this::ended);
    }

    private static ObjectNode withoutCheck(ReviewTarget target, String reason) {
        var body = object().put("kind", "unchecked")
                .put("target", target.getId().toString())
                .put("reason", reason);
        var coverage = body.putArray("coverage").addObject().put("step", "end");
        for (var key : List.of("receipts", "read", "presented", "omitted")) coverage.putArray(key);
        return body;
    }

    /** The admission tells a target with a check. A test tells nobody. */
    private void tellWithoutCheck(Review review, ReviewTarget target) {
        if (review.getKind() == ReviewKind.TRIAL) return;
        events.publishEvent(new ChecksAdmitted(
                target.getWorkspaceId(),
                target.getItemId(),
                target.getReviewId(),
                target.getRunId(),
                List.of(),
                List.of(new ChecksAdmitted.WithoutCheck(
                        target.getPracticeId(),
                        target.getPracticeVersionId(),
                        target.getPerson(),
                        target.getRole(),
                        Objects.requireNonNullElse(target.getReason(), "CHECKED")))));
    }

    private static void unchecked(ReviewTarget target, String reason) {
        log.atInfo()
                .addKeyValue("event.name", "practice_review.practice_without_result")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, target.getWorkspaceId())
                .addKeyValue(StructuredLogKeys.REVIEW_ID, target.getReviewId())
                .addKeyValue("runtime.run", target.getRunId())
                .addKeyValue("practice.id", target.getPracticeId())
                .addKeyValue("runtime.reason", reason)
                .log("A practice ended without a check");
    }

    /** The run is done with a practice of an item when it closed each person of it, with or without a check. */
    private void ended(ReviewItem item) {
        if (item.getAttemptedAt() == null) item.setAttemptedAt(clock.instant());
    }

    private boolean startedBeforeStop(Review review) {
        var started = review.firstStartedAt();
        var stopped = stop.lastOn();
        return started != null && stopped != null && !started.isAfter(stopped);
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
            else ended(item);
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
            }
        }
        // The stop refuses the calls of a run, so the run can end before EmergencyStopReviews ends its review.
        boolean stopped = partial && startedBeforeStop(review);
        var status = stopped ? ReviewStatus.CANCELLED : partial ? ReviewStatus.PARTIAL : ReviewStatus.COMPLETE;
        var reason = stopped ? ReviewStopReason.EMERGENCY_STOP : partial ? ReviewStopReason.EXECUTION_INCOMPLETE : null;
        closure.close(
                review,
                status,
                reason,
                clock.instant(),
                all.stream().anyMatch(t -> t.getCheckId() != null) || answers.any(ws, id));
        var account = review.getRequestedById();
        if (review.isSavedTrial() && account != null && review.getChecks().has("experiment"))
            events.publishEvent(new TrialFinished(
                    ws,
                    account,
                    id,
                    review.getChecks().at("/experiment/workflow").asString()));
    }
}
