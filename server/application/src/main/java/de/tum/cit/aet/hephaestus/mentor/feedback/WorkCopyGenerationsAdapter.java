package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkCopyGenerationsAdapter implements WorkCopyGenerations {
    private final AgentActions actions;
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final Evidence evidence;
    private final FeedbackSendQueue sends;
    private final WorkCopyGenerationRepository generations;
    private final ObjectMapper mapper;

    @Override
    @Transactional
    public void raiseFloor(long workspaceId, long accountId, String copyLane, int observedMax) {
        floor(workspaceId, accountId, copyLane, observedMax);
    }

    // The checks live here, not in the repository: its proxy turns these exceptions into data access errors.
    private void floor(long workspaceId, long accountId, String copyLane, int observedMax) {
        if (observedMax < 1 || observedMax == Integer.MAX_VALUE)
            throw new IllegalArgumentException("A provider generation must leave room for the next copy.");
        if (generations
                .write(workspaceId, accountId, copyLane, observedMax, false)
                .isEmpty())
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
        // A rejection holds the feedback and then withdraws this action. Waiting for the feedback here closes a cycle.
        var row = feedback.lockIfFree(feedbackId, workspaceId).orElse(null);
        if (row == null)
            return feedback.findByIdAndWorkspaceId(feedbackId, workspaceId).isPresent() ? Adoption.BUSY : Adoption.GONE;
        if (row.getDeveloperId() != accountId || row.getDestination() != FeedbackDestination.ON_WORK)
            throw new IllegalArgumentException("The feedback does not own the found copy lane.");
        String target = evidence.work(workspaceId, Objects.requireNonNull(row.getItemId()))
                .orElseThrow()
                .target();
        // The copy lane names the account that the copy was queued for, which a claim can change since. The lane of the
        // action names only the work, so a match of that lane with the current target still proves the same target.
        if (!new WorkCopyDelivery(workspaceId, target, accountId).lane().equals(copyLane)
                && !FeedbackSendQueue.workLane(workspaceId, target).equals(source.laneKey()))
            throw new IllegalArgumentException("The provider target changed since the copy was enqueued.");

        var planned = copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                .collect(Collectors.toMap(WorkCopyDelivery::part, Function.identity()));
        var provisional = mapper.createObjectNode();
        if (found.isEmpty()) throw new IllegalArgumentException("A found copy has no native parts.");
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
            // The review package contributes its generation but has no editable copy.
            if ("package".equals(part.part())) continue;
            var copy = planned.get(part.part());
            if (copy == null) throw new IllegalArgumentException("A found part does not identify one planned copy.");
            if (copy.getPath() != null && thread == null)
                throw new IllegalArgumentException("The found anchored note has no thread reference.");
            var locator = provisional.putObject(copy.getId().toString());
            locator.put("nativeRef", part.nativeRef());
            locator.put("marker", marker);
            locator.put("key", part.deliveryKey() + ":" + part.part());
            if (thread != null) locator.put("threadRef", thread);
            if (url != null) locator.put("url", url);
        }
        floor(workspaceId, accountId, copyLane, observedMax);
        if (!actions.replaceUnstartedCopy(workspaceId, actionId))
            throw new IllegalStateException("The locked action could not be replaced.");
        var composition = (ObjectNode) row.getComposition().deepCopy();
        composition.set("restoreProvisional", provisional);
        row.setComposition(composition);
        sends.adopt(row);
        return Adoption.REPLACED;
    }
}
