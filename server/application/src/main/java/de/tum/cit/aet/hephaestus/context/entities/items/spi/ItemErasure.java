package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.util.Collection;

/**
 * A module that keeps something about items erases it here when Work erases the items or their words. Work says why, and
 * each module decides by the {@link Reason} what of its own goes. The sources are mirrored Outline documents and Slack
 * threads.
 *
 * <p>Work first locks the documents or the channels that own the threads. It calls the modules in their {@code @Order},
 * Reviews before the Mentor. Any source deletion comes last. A failure in a module rolls back the transaction and leaves
 * the items as they were. A module takes its locks before it deletes ({@code docs/contributor/transactions.mdx} § Lock
 * in one order). A call for items that are already erased finds nothing to do.
 *
 * <p>Work makes no call when a connection ends: each module then erases its own part as a {@code ConnectionDataErasure}.
 */
public interface ItemErasure {
    /** The caller resolves the selected workspace item IDs while it holds the provider rows. */
    void erase(long workspaceId, ItemKind kind, Collection<Long> itemIds, Reason reason);

    /** The connection identifies the selected document copy. */
    void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> itemIds, Reason reason);

    /** Why Work erases the items. */
    enum Reason {
        /**
         * The tool no longer lists the item where Hephaestus reads it, for example because somebody deleted it there or
         * moved it to a place that Hephaestus does not read. A later sync can bring the item back.
         */
        DELETED_AT_TOOL,
        /**
         * Hephaestus may no longer keep the item: an administrator removed its source here, or the consent to read the
         * source ended, whoever ended it.
         */
        REMOVED_HERE,
        /** The item reached the end of the time for which Hephaestus keeps it. */
        TOO_OLD
    }
}
