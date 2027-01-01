package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.Set;

/**
 * Whether a stored source names a person who was removed, or whose removal runs. The holder of the source says whom it
 * names now, also after a sync wrote it again, and Accounts says which of these people are restricted.
 *
 * <p>Each answer takes several reads in the caller's transaction. In a {@code READ COMMITTED} transaction they can show
 * different moments.
 *
 * <p>The answer says nothing about access. A source that the workspace does not hold is not suppressed, so the caller
 * checks access itself.
 */
public interface SourceSuppressions {
    /** Resolve the exact source of an item before checking its people. A missing source withholds the item. */
    SourceSuppression cause(ItemRef item);

    Set<Long> suppressedItems(long workspaceId, ItemKind kind, Collection<ItemRef> items);

    boolean isSuppressed(long workspaceId, String itemKind, long sourceId);

    /** {@link #isSuppressed} with its cause, for a stage that records why it stopped. */
    SourceSuppression cause(long workspaceId, String itemKind, long sourceId);

    /**
     * {@link #isSuppressed} of many sources of one kind: the sources among them that are suppressed. A source is
     * suppressed when any person its attribution names is: each person is checked once for all sources. A kind that no
     * holder attributes fails closed: no one can tell whom its sources name, so every one is suppressed. A caller must
     * therefore only withhold a suppressed source, never delete it or record a restriction from it.
     */
    Set<Long> suppressed(long workspaceId, String itemKind, Collection<Long> sourceIds);
}
