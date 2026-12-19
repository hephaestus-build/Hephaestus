package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.action.ActionCheck;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.delivery.PriorWrites;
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
    private final AgentActions actions;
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

        if (!evidence.recovered().isEmpty()) {
            recoverPosted(row, evidence);
            // A send that reconciles an uncertain write ends here, not in its own finish: the recovered copies resolve
            // that write, or its work-target lane stays blocked for every later copy. A started copy took a receipt
            // above only from its own marker.
            PriorWrites.resolve(
                    actions, workspaceId, check.payload(), copies.lockByFeedbackId(workspaceId, row.getId()));
        }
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
            if (FeedbackRestoreLookup.awaitsReceipt(copy))
                changed |= copies.recoverPosted(workspaceId, row.getId(), copy.getId(), marker, at) > 0;
        }
        if (changed) {
            var projection = FeedbackSendStateMachine.project(row, copies.lockByFeedbackId(workspaceId, row.getId()));
            outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
        }
    }
}
