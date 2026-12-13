package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.action.ActionCheck;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.delivery.FeedbackSendStateMachine;
import de.tum.cit.aet.hephaestus.practices.feedback.delivery.PriorWrites;
import de.tum.cit.aet.hephaestus.practices.spi.WorkCopyGenerations;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
            var proof = recoverPosted(row, evidence);
            PriorWrites.resolve(
                    actions,
                    workspaceId,
                    check.payload(),
                    copies.lockByFeedbackId(workspaceId, row.getId()),
                    copy -> Objects.equals(proof.get(copy.getId()), copy.getExternalRef()));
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

    private Map<UUID, String> recoverPosted(Feedback row, FeedbackRestoreCheck.Evidence evidence) {
        long workspaceId = row.getWorkspaceId();
        var at = clock.instant();
        var proof = new HashMap<UUID, String>();
        boolean changed = false;
        for (var copy : copies.lockByFeedbackId(workspaceId, row.getId())) {
            var marker = evidence.recovered().get(FeedbackRestoreLookup.part(copy));
            if (marker == null) continue;
            if (copy.getWriteStartedAt() != null) {
                if (!FeedbackRestoreLookup.StartedPart.of(copy).matches(marker)) continue;
                proof.put(copy.getId(), marker.nativeRef());
            }
            if (FeedbackRestoreLookup.awaitsReceipt(copy))
                changed |= copies.recoverPosted(
                                workspaceId,
                                row.getId(),
                                copy.getId(),
                                marker.nativeRef(),
                                marker.threadRef(),
                                at,
                                marker.noteForm() == DeliveryMarkers.NoteForm.FILE)
                        > 0;
        }
        if (changed) {
            var projection = FeedbackSendStateMachine.project(row, copies.lockByFeedbackId(workspaceId, row.getId()));
            outcomes.update(row, projection.state(), projection.stopReason(), projection.deliveredAt());
        }
        return proof;
    }
}
