package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkCopyGenerationsAdapter implements WorkCopyGenerations {
    private final AgentActions actions;
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final Evidence evidence;
    private final FeedbackBasisRepository basis;
    private final FeedbackSendQueue sendQueue;
    private final FoundCopies recovered;
    private final WorkCopyGenerationRepository generations;

    @Override
    @Transactional
    public void raiseFloor(long workspaceId, long accountId, String copyLane, int observedMax) {
        floor(workspaceId, accountId, copyLane, observedMax);
    }

    // The checks live here, not in the repository: its proxy turns these exceptions into data access errors.
    private void floor(long workspaceId, long accountId, String copyLane, int observedMax) {
        if (observedMax < 1 || observedMax == Integer.MAX_VALUE)
            throw new IllegalArgumentException("A provider generation must leave room for the next copy.");
        if (generations.raise(workspaceId, accountId, copyLane, observedMax).isEmpty())
            throw new IllegalStateException("A copy generation lane already belongs to another account.");
    }

    @Override
    @Transactional
    public Adoption adoptAfterRestore(
            long workspaceId, UUID actionId, long accountId, String copyLane, int observedMax, List<FoundPart> found) {
        var source =
                actions.lockCopyForRestore(workspaceId, actionId, accountId).orElse(null);
        if (source == null || !source.state().canTransitionTo(ActionState.CANCELLED)) return Adoption.GONE;
        if (source.started()) return Adoption.STARTED;
        if (source.payload() == null
                || !copyLane.equals(source.payload().path("copyLane").asString()))
            throw new IllegalArgumentException("The action does not belong to the found copy lane.");
        UUID feedbackId = FeedbackSendQueue.feedbackOf(source.idempotencyKey());
        // The settlement of the restore check holds the feedback since before it locked the action.
        var row = feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId).orElse(null);
        if (row == null) return Adoption.GONE;
        if (row.getDeveloperId() != accountId || row.getDestination() != FeedbackDestination.ON_WORK)
            throw new IllegalArgumentException("The feedback does not own the found copy lane.");
        String target = evidence.work(workspaceId, Objects.requireNonNull(row.getItemId()))
                .orElseThrow()
                .target();
        // The copy lane names the account that the copy was queued for, which a claim can change since. The lane of the
        // action names only the work, so a match of that lane with the current target still proves the same target.
        var work = new WorkCopyDelivery(workspaceId, target, accountId);
        if (!work.lane().equals(copyLane)
                && !FeedbackSendQueue.workLane(workspaceId, target).equals(source.laneKey()))
            throw new IllegalArgumentException("The provider target changed since the copy was enqueued.");

        var recoverable = copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.PLANNED || FeedbackRestoreLookup.heldBack(copy))
                .collect(Collectors.toMap(WorkCopyDelivery::part, Function.identity()));
        if (found.isEmpty()) throw new IllegalArgumentException("A found copy has no native parts.");
        var problemIds = basis.findProblemIds(workspaceId, feedbackId);
        var parts = new HashSet<String>();
        var nativeRefs = new HashSet<String>();
        for (var part : found) {
            String thread = part.threadRef();
            String url = part.url();
            if (part.generation() < 1 || part.generation() > observedMax)
                throw new IllegalArgumentException("A found part's generation is outside the observed lane.");
            String marker = DeliveryKeys.workMarker(copyLane, part.generation(), part.deliveryKey(), part.part());
            if (part.nativeRef().isBlank()
                    || (thread != null && thread.isBlank())
                    || (url != null && url.isBlank())
                    || DeliveryKeys.trailingWorkMarkers(marker).size() != 1)
                throw new IllegalArgumentException("A found part has no valid provider reference and marker.");
            // A native part carries one marker, so two found parts never share a part name or a provider reference.
            if (!parts.add(part.part()) || !nativeRefs.add(part.nativeRef()))
                throw new IllegalArgumentException("A found part does not identify one planned copy.");
            // The package marker raises the floor. The package has no copy row.
            if ("package".equals(part.part())) continue;
            var copy = recoverable.get(part.part());
            if (copy == null) throw new IllegalArgumentException("A found part does not identify one planned copy.");
            if (copy.getPath() != null && thread == null)
                throw new IllegalArgumentException("The found anchored note has no thread reference.");
            if (copies.otherFeedbackRecords(workspaceId, feedbackId, part.nativeRef())) continue;
            copies.locate(copy, part.nativeRef(), url, thread, marker, part.deliveryKey() + ":" + part.part());
            if (!work.key(FeedbackSendAction.POST, problemIds, part.generation())
                    .equals(part.deliveryKey())) continue;
            copies.mark(copy, marker);
            if (!recovered.record(
                    copy,
                    new DeliveryMarkers.Marker(
                            part.deliveryKey(),
                            part.nativeRef(),
                            thread,
                            copyLane,
                            part.generation(),
                            part.part(),
                            null,
                            List.of(),
                            false)))
                throw new IllegalStateException("The found comment could not become a posting receipt.");
        }
        floor(workspaceId, accountId, copyLane, observedMax);
        if (!actions.replaceUnstartedCopy(workspaceId, actionId))
            throw new IllegalStateException("The locked action could not be replaced.");
        copies.withholdPlanned(workspaceId, feedbackId, FeedbackStopReason.LINEAGE_CLOSED.name());
        recovered.project(row);
        sendQueue.selectCorrections(row);
        if (copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                .anyMatch(copy -> copy.needsRemoval()
                        || (copy.getState() == FeedbackCopyState.POSTED && "GONE".equals(copy.getWanted()))))
            sendQueue.follow(row);
        return Adoption.REPLACED;
    }
}
