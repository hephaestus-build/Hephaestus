package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** The uncertain write that a send reconciles. A send that settles and a restore check that recovers it both resolve it. */
public final class PriorWrites {
    private PriorWrites() {}

    /**
     * Resolves the uncertain write that a send reconciles ({@code payload.reconciles}) once each copy that this write
     * started is known: found when one has a receipt, absent when each read back absent. While such a copy is still
     * unknown, the write stays unresolved and its lane stays blocked. Returns false while a copy still needs proof.
     *
     * <p>A copy belongs to the write when its stored marker carries the write's delivery key: a post or an edit writes
     * that key into the marker of each copy it plans. An action from before delivery keys has a key that no copy
     * carries, and a copy from before them carries none, so when no started copy carries the key, every started copy
     * counts. A receipt never changes, and a copy that has one never writes again, so it proves the write that stored
     * it. If erasure removed every started copy, the send ends and the resolution stays unset.
     */
    public static boolean resolve(
            AgentActions actions, long workspaceId, JsonNode payload, List<FeedbackCopy> children) {
        var prior = payload.path("reconciles");
        return !prior.isString() || resolve(actions, workspaceId, UUID.fromString(prior.asString()), children);
    }

    /** {@link #resolve(AgentActions, long, JsonNode, List)} for the write of {@code priorId}. */
    static boolean resolve(AgentActions actions, long workspaceId, UUID priorId, List<FeedbackCopy> children) {
        var started = children.stream()
                .filter(copy -> copy.getWriteStartedAt() != null)
                .toList();
        var key = actions.deliveryKey(workspaceId, priorId);
        var own = started.stream()
                .filter(copy -> key.isPresent() && key.equals(markerKey(copy)))
                .toList();
        var owed = own.isEmpty() ? started : own;
        if (owed.isEmpty()) return true;
        if (owed.stream()
                .anyMatch(copy -> copy.getExternalRef() == null && copy.getReadback() != FeedbackCopyReadback.ABSENT))
            return false;
        boolean found = owed.stream().anyMatch(copy -> copy.getExternalRef() != null);
        actions.resolveUncertainty(
                workspaceId, priorId, found ? UncertaintyResolution.FOUND : UncertaintyResolution.ABSENT);
        return true;
    }

    private static Optional<String> markerKey(FeedbackCopy copy) {
        String marker = copy.getWriteMarker();
        return marker == null
                ? Optional.empty()
                : DeliveryKeys.workMarkerOf(marker).map(DeliveryKeys.WorkMarker::key);
    }
}
