package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The generation of each copy lane of a copy on the work (DELIVERY-KEY-INTERFACE § I-4). The restore check reads the
 * markers at the provider and moves the lanes past them, so a regenerated copy never reuses a marker. A delivery key never
 * changes once its action exists: a copy that must move is replaced, not rewritten.
 */
public interface WorkCopyGenerations {

    /** Raises the lane's last generation to {@code observedMax}. It never lowers it. */
    void raiseFloor(long workspaceId, long accountId, String copyLane, int observedMax);

    /**
     * Replaces an unstarted copy action whose target already holds a lost post of the same lane, in one transaction under
     * the action lock and then the feedback lock. It raises the floor, records {@code found} as provisional provider
     * references of the copy, ends the action {@code CANCELLED}/{@code SUPERSEDED}, and enqueues the same content as an
     * edit of those parts at the next generation, with a new key. The edit proves ownership with each part's observed
     * marker. Published history is written only when readback confirms the edit: Hephaestus holds no text of the lost
     * post.
     */
    Adoption adoptAfterRestore(
            long workspaceId, UUID actionId, long accountId, String copyLane, int observedMax, List<FoundPart> found);

    /**
     * A native part found by its marker; {@code deliveryKey} is the key in that marker, and {@code threadRef} the GitLab
     * discussion of an anchored part (null elsewhere), which proves the part's ownership and position.
     */
    record FoundPart(
            String part, String nativeRef, @Nullable String threadRef, String deliveryKey) {}

    enum Adoption {
        /** The unstarted action was replaced by an edit of the found post. */
        REPLACED,
        /** The action's write started; readback or reconciliation decides, and nothing changed. */
        STARTED,
        /** The action has ended; nothing changed. */
        GONE
    }
}
