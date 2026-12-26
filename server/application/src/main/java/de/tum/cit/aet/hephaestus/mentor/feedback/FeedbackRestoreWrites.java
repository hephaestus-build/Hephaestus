package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Applies a target read under its action's check token. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackRestoreWrites {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final FeedbackOutcomes outcomes;
    private final RestoreCheckStore checks;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(ActionCheck check, FeedbackRestoreCheck.Evidence evidence, WorkCopyGenerations generations) {
        long workspaceId = Objects.requireNonNull(check.workspaceId());
        var row = feedback.lockByIdAndWorkspaceId(evidence.feedbackId(), workspaceId)
                .orElse(null);
        if (row == null) return;

        for (var floor : evidence.floors())
            generations.raiseFloor(workspaceId, floor.accountId(), floor.lane(), floor.generation());
        checks.recordTargetRead(workspaceId, evidence.target(), check.barrierHeldSince());

        if (!evidence.recovered().isEmpty()) recoverPosted(row, evidence);
        var adoption = evidence.adoption();
        if (adoption != null)
            generations.adoptAfterRestore(
                    workspaceId,
                    check.id(),
                    evidence.accountId(),
                    adoption.lane(),
                    adoption.generation(),
                    adoption.parts());
    }

    private void recoverPosted(Feedback row, FeedbackRestoreCheck.Evidence evidence) {
        long workspaceId = row.getWorkspaceId();
        var at = clock.instant();
        boolean changed = false;
        for (var copy : copies.lockByFeedbackId(workspaceId, row.getId())) {
            var marker = evidence.recovered().get(FeedbackRestoreLookup.part(copy));
            if (marker == null) continue;
            if (copy.getWriteStartedAt() != null
                    && !FeedbackRestoreLookup.StartedPart.of(copy).matches(marker)) continue;
            boolean withheld = FeedbackRestoreLookup.withheldByMark(copy);
            // A later send can have posted the copy, and a copy that was withheld before its first send has no marker.
            // The readback of a started write needs a marker on each posted copy. A restored note compares its own.
            if (withheld && copies.planFound(workspaceId, row.getId(), copy.getId()) > 0)
                copies.storeFoundMarker(
                        workspaceId,
                        row.getId(),
                        copy.getId(),
                        DeliveryKeys.workMarker(
                                Objects.requireNonNull(marker.lane()),
                                Objects.requireNonNull(marker.gen()),
                                marker.key(),
                                Objects.requireNonNull(marker.part())));
            if (withheld || FeedbackRestoreLookup.awaitsReceipt(copy))
                changed |= copies.recoverPosted(workspaceId, row.getId(), copy.getId(), marker, at) > 0;
        }
        if (changed) {
            var projection = FeedbackSendStateMachine.project(row, copies.lockByFeedbackId(workspaceId, row.getId()));
            outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
        }
    }
}
