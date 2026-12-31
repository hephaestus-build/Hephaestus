package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentoring.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackDeliveryPolicy {
    private final FeedbackRepository feedback;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopyRepository copies;
    private final FeedbackGate gate;
    private final FeedbackSendQueue sendQueue;

    /** {@link FeedbackGate#hold} for the send of the feedback. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Feedback row) {
        return gate.hold(row);
    }

    public FeedbackCheck check(Feedback row, FeedbackCheckStage stage) {
        return record(row, gate.evaluate(row, stage));
    }

    /** {@link FeedbackGate#stoppedSinceReview}. */
    public boolean stoppedSinceReview(Feedback row) {
        return gate.stoppedSinceReview(row);
    }

    /**
     * {@link #check} for the pieces of one workspace, decided by one gate read and keyed by feedback id.
     */
    public Map<UUID, FeedbackCheck> checkAll(long workspaceId, List<Feedback> rows, FeedbackCheckStage stage) {
        var checks = gate.evaluateAll(workspaceId, rows, stage);
        rows.forEach(row -> {
            var check = checks.get(row.getId());
            if (check != null) record(row, check);
        });
        return checks;
    }

    private FeedbackCheck record(Feedback row, FeedbackCheck check) {
        Map<FeedbackCheckStage, FeedbackChecks> checks = new EnumMap<>(FeedbackCheckStage.class);
        checks.putAll(row.getChecks());
        checks.put(check.stage(), new FeedbackChecks(List.of(check), check.checkedAt()));
        feedback.updateChecks(row.getWorkspaceId(), row.getId(), checks);
        row.setChecks(Map.copyOf(checks));
        return check;
    }

    public void withhold(Feedback row, FeedbackStopReason reason) {
        copies.withholdPlanned(row.getWorkspaceId(), row.getId(), reason.name());
        var children = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), row.getId());
        var projection = FeedbackSendStateMachine.project(row, children, reason);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }

    /**
     * Ends the unsent copies of feedback whose place on the work newer feedback took. They keep no reason of their own:
     * the later generation in their lane is the reason. Feedback without a post is then replaced.
     */
    public void replaceUnsent(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        copies.restoreUnsent(workspaceId, row.getId());
        copies.withholdPlanned(workspaceId, row.getId(), null);
        var children = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, row.getId());
        if (row.getDeliveredAt() == null && children.stream().allMatch(copy -> copy.getPostedAt() == null)) {
            outcomes.update(row, FeedbackState.REPLACED, null, null);
            return;
        }
        var projection = FeedbackSendStateMachine.project(row, children);
        outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
    }

    /**
     * Decides a prepared piece. A copy on the work that is then sent on its own starts its first write by
     * {@code deadline} or never ({@link OnWorkCopyDeadline}).
     * {@code basis} is what Reviews answered for each result that the piece rests on, which the transaction still holds.
     */
    public void prepared(Feedback row, Instant deadline, Collection<Results.Held> basis) {
        if (row.getState() != FeedbackState.READY) return;
        boolean marked = false;
        boolean ended = false;
        boolean workChanged = false;
        for (var held : basis) {
            switch (held) {
                case Results.Held.MarkedIncorrect _ -> marked = true;
                case Results.Held.Lapsed lapsed -> {
                    ended = true;
                    workChanged |= lapsed.reason() == NoLongerHolds.WORK_CHANGED;
                }
                // The gate refuses each migrated result, with or without its text, so this reason adds nothing here.
                case Results.Held.Emptied _ -> {}
                case Results.Held.Stands _ -> {}
                // The piece has no basis row for a result that is gone: preparation refused it before this.
                case Results.Held.Deleted _ -> {}
            }
        }
        var evaluated = gate.evaluate(row, FeedbackCheckStage.COMPOSITION);
        // Reviews answered under its locks, so its answer decides, also when the gate read the results otherwise.
        var check = record(row, ended ? evaluated.withEndedResult(workChanged) : evaluated);
        // A copy on the work that rests on a marked result names the mark, whatever stops the others.
        if (marked && row.getDestination() == FeedbackDestination.ON_WORK)
            copies.withholdIncorrect(row.getWorkspaceId(), row.getId());
        if (!check.allowed()) {
            withhold(row, Objects.requireNonNull(check.reason()));
        } else if (row.getDestination() == FeedbackDestination.ON_WORK) {
            var automatic = check(row, FeedbackCheckStage.AUTOMATIC);
            if (!automatic.allowed()) withhold(row, Objects.requireNonNull(automatic.reason()));
            else if (!sendQueue.queueBySeal(row, deadline)) withhold(row, FeedbackStopReason.ITEM_NOT_VISIBLE);
        }
    }
}
