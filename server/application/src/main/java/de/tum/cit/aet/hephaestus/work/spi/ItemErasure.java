package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Collection;

/**
 * A module that keeps something about items erases it here when Work erases the items or their words. Work says why, and
 * each module decides by the {@link Reason} what of its own goes.
 *
 * <p>Work locks its rows first. It then calls every module in the {@code @Order} of the implementations, Reviews before
 * the Mentor, and deletes its rows last. All of it is one transaction, so a failure in a module keeps the items too. A
 * module takes its locks before it deletes ({@code docs/contributor/transactions.mdx} § Lock in one order). A call for
 * items that are already erased finds nothing to do.
 */
public interface ItemErasure {
    /**
     * @param sourceIds the ids of the items' rows in Work's copy of the tool ({@link ItemRef#sourceId()}). A row can be
     *     erased before it became an item, so a module that finds its data by the row must not look for an item first
     */
    void erase(long workspaceId, ItemKind kind, Collection<Long> sourceIds, Reason reason);

    /** Why Work erases the items. */
    enum Reason {
        /**
         * Somebody deleted the item at the tool, and Hephaestus still reads the source that held it. A later sync can
         * bring the item back.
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
