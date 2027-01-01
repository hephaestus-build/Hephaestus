package de.tum.cit.aet.hephaestus.context.commands.spi;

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
     * Records the addresses of found comments and cancels the unstarted action. Raises the floor to the highest
     * observed generation. A package marker raises the floor and has no comment address.
     *
     * <p>The caller holds the feedback, then the action. Adoption then locks the copies and the generation lane.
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
        /** The unstarted action ended and the found comments were recorded. */
        REPLACED,
        /** The action's write started; readback or reconciliation decides, and nothing changed. */
        STARTED,
        /** The action has ended; nothing changed. */
        GONE
    }
}
