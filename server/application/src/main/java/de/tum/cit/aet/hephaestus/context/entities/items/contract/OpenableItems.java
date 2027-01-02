package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Whether one member may open items in their tool now. */
public interface OpenableItems {
    /**
     * Asks the tools of {@code itemIds}, so the caller holds no transaction. An item is left out unless its tool
     * confirms the access: a missing item is unknown, removed, of another workspace, or closed to this member.
     */
    Opening open(long workspaceId, long accountId, Collection<Long> itemIds);

    /**
     * {@link #open} through this connection only, for words that it read. Submitted work opens only without one, and the
     * work of a tool only with one.
     */
    Opening through(long workspaceId, long accountId, @Nullable Long connectionId, Collection<Long> itemIds);

    /** One answer of the tools. */
    interface Opening {
        /** The items that the member may open. */
        Set<Long> items();

        /** The revision of each open item as its page names it. An item of a tool that names none is absent. */
        Map<Long, String> revisions();

        /** Those of {@link #items} that still stand, asked again after the caller read its rows. */
        Set<Long> recheck();
    }
}
