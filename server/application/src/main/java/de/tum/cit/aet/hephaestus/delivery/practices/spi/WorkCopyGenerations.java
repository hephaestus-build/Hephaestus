package de.tum.cit.aet.hephaestus.delivery.practices.spi;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The generation of each copy lane of a copy on the work (DELIVERY-KEY-INTERFACE § I-4). The restore check reads the
 * markers at the provider and moves the lanes past them, so a regenerated copy never reuses a marker. A delivery key never
 * changes once its action exists: a copy that must move is replaced, not rewritten.
 */
public interface WorkCopyGenerations {

    /**
     * Raises the lane's last generation to {@code observedMax}. It never lowers it.
     *
     * @throws IllegalArgumentException if {@code observedMax} is below 1 or leaves no generation for the next copy
     * @throws IllegalStateException if the lane belongs to another account
     */
    void raiseFloor(long workspaceId, long accountId, String copyLane, int observedMax);

    /**
     * Replaces an unstarted copy action whose target already holds a lost post of the same lane, in one transaction. It
     * raises the floor, records {@code found} as provisional provider references of the copy, ends the action
     * {@code CANCELLED}/{@code SUPERSEDED}, and enqueues the same content as an edit of those parts at the next
     * generation, with a new key. The edit proves ownership with each part's own observed marker, at that part's
     * generation, not at {@code observedMax}. Published history is written only when readback confirms the edit:
     * Hephaestus holds no text of the lost post. A package marker counts toward the floor but has no editable copy.
     *
     * <p>Lock order: the action, then the feedback without waiting, then its copies, then the generation lane. A first
     * write ({@code ActionStore.beginWrite}, then the copy fence) and a restore check (its settle, then the feedback's
     * end hook) also take the action before the feedback. A domain change, such as a rejection, takes the feedback and
     * then withdraws the unstarted action. While another transaction holds the feedback, adoption returns
     * {@link Adoption#BUSY} and changes nothing, so it never waits in a cycle with that change.
     */
    Adoption adoptAfterRestore(
            long workspaceId, UUID actionId, long accountId, String copyLane, int observedMax, List<FoundPart> found);

    /**
     * A native part found by its marker. {@code deliveryKey} and {@code generation} are the key and the generation in
     * that marker. A newer draft or pending review of the lane can raise {@code observedMax} above that generation.
     * {@code threadRef} is the GitHub review thread or GitLab discussion of an anchored part (null elsewhere), which
     * proves its ownership and position. {@code url} is the provider's link to the part, which the posted copy keeps.
     */
    record FoundPart(
            String part,
            String nativeRef,
            @Nullable String threadRef,
            String deliveryKey,
            int generation,
            @Nullable String url) {}

    enum Adoption {
        /** The unstarted action was replaced by an edit of the found post. */
        REPLACED,
        /** The action's write started; readback or reconciliation decides, and nothing changed. */
        STARTED,
        /** The action has ended; nothing changed. */
        GONE,
        /** Another transaction holds the feedback; nothing changed, and adoption can run again. */
        BUSY
    }
}
