package de.tum.cit.aet.hephaestus.workspaces.event;

import java.util.List;

/**
 * Signals that these mirrored Outline documents lose their words: a tombstone, a collection removal or a disconnect.
 * The Outline module publishes it synchronously, inside the erasing transaction, after it holds every document row
 * that it will change. A listener joins that transaction and erases what Hephaestus wrote from the documents, so a
 * failure rolls the erasure back. The purge of old tombstones publishes nothing, because the tombstone already did. A
 * workspace purge ends the workspace's connections first, as a disconnect does, so it publishes for them too.
 *
 * @param documentIds {@code outline_document.id} of each document
 * @param removed whether an admin removed the documents from the mirror; false for a tombstone, which a later sync can
 *     take back (ADR 0094)
 */
public record OutlineDocumentsErasedEvent(long workspaceId, List<Long> documentIds, boolean removed) {
    public OutlineDocumentsErasedEvent {
        documentIds = List.copyOf(documentIds);
    }
}
