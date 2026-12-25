package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** The uncertain write of a feedback. The recheck that reconciles it and the end of every send of the feedback resolve it. */
final class PriorWrites {
    private PriorWrites() {}

    /**
     * Resolves the uncertain write {@code priorId} once each copy that this write started is known: found when one has a
     * receipt, absent when each read back absent. While such a copy is still unknown, the write stays unresolved and its
     * lane stays blocked. Returns false while a copy still needs proof.
     *
     * <p>A copy belongs to the write when its stored marker carries the write's delivery key: a post or an edit writes
     * that key into the marker of each copy it plans. An action from before delivery keys has a key that no copy
     * carries, and a copy from before them carries none, so when no started copy carries the key, every started copy
     * counts. A post that an earlier release queued can also write a copy that keeps an earlier key: the removal of a mark
     * restored it while the post waited. So a started copy that is still unknown holds the write whatever key it
     * carries.
     *
     * <p>A copy that the provider never took has no write fence any more, and its readback says {@code ABSENT}. It
     * counts for the write whose key it carries. A copy without a key counts when no copy carries the key.
     *
     * <p>A receipt never changes, and a copy that has one never writes again, so it proves the write that stored it. If
     * erasure removed every started copy, the send ends and the resolution stays unset.
     */
    static boolean resolve(AgentActions actions, long workspaceId, UUID priorId, List<FeedbackCopy> children) {
        var started = children.stream()
                .filter(copy -> copy.getWriteStartedAt() != null)
                .toList();
        var key = actions.deliveryKey(workspaceId, priorId);
        var own = children.stream()
                .filter(copy -> copy.getWriteStartedAt() != null || neverTaken(copy))
                .filter(copy -> key.isPresent() && key.equals(markerKey(copy)))
                .toList();
        var owed = !own.isEmpty()
                ? own
                : children.stream()
                        .filter(copy -> copy.getWriteStartedAt() != null
                                || (neverTaken(copy) && markerKey(copy).isEmpty()))
                        .toList();
        if (owed.isEmpty()) return true;
        if (owed.stream().anyMatch(PriorWrites::unproven)
                || started.stream()
                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED && unproven(copy)))
            return false;
        boolean found = owed.stream().anyMatch(copy -> copy.getExternalRef() != null);
        actions.resolveUncertainty(
                workspaceId, priorId, found ? UncertaintyResolution.FOUND : UncertaintyResolution.ABSENT);
        return true;
    }

    private static boolean neverTaken(FeedbackCopy copy) {
        return copy.getWriteStartedAt() == null && copy.getReadback() == FeedbackCopyReadback.ABSENT;
    }

    private static boolean unproven(FeedbackCopy copy) {
        return copy.getExternalRef() == null && copy.getReadback() != FeedbackCopyReadback.ABSENT;
    }

    private static Optional<String> markerKey(FeedbackCopy copy) {
        String marker = copy.getWriteMarker();
        return marker == null
                ? Optional.empty()
                : DeliveryKeys.workMarkerOf(marker).map(DeliveryKeys.WorkMarker::key);
    }
}
