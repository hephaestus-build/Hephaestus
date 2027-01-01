package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface ItemSource {
    boolean supports(ItemRef item);

    /** Only an unchanged fence lets the provider complete a version after the observation. */
    default Optional<String> pendingFence(ItemRef item) {
        return Optional.empty();
    }

    /** Evidence captured under the item lock, including the unversioned record for a pending fence. */
    default @Nullable String retain(ItemRef item, @Nullable ItemVersion version, FoundBy foundBy) {
        return null;
    }

    Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items);

    /**
     * The version {@link #pin} would pin now, read from the stored work alone, without a snapshot, a capture or a
     * provider call. Empty where the source states no such version; unavailable work fails as {@link #pin} does.
     */
    default Optional<ItemVersion> currentVersion(ItemRef item) {
        return Optional.empty();
    }

    /**
     * The work as it is now, or at {@code requested}. A source says why it has no snapshot with the
     * {@link ItemCaptureException} code: {@link ItemCaptureCode#ITEM_REMOVED} when the work was deleted,
     * {@link ItemCaptureCode#ITEM_NOT_VISIBLE} when this server may no longer read it, and
     * {@link ItemCaptureCode#CONSENT_WITHHELD} when consent to read it ended. A caller maps each code to its own reason,
     * because a lost permission is not removed work.
     */
    ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested);

    /**
     * Whether the tool refuses this server's access to {@code item} now and can accept it again, with the work itself
     * still stored and consented. {@link #pin} then fails with {@link ItemCaptureCode#SOURCE_NOT_READY}. A caller waits
     * for the item, and spends no attempt on it and decides nothing about it.
     */
    default boolean refusedForNow(ItemRef item) {
        return false;
    }
}
