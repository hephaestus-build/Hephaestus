package de.tum.cit.aet.hephaestus.workspaces.event;

import java.util.List;

/**
 * Signals that these mirrored Outline documents lose their words: a tombstone, a collection removal or a disconnect.
 * The Outline module publishes it synchronously, inside the erasing transaction, after it holds every document row
 * that it will change. A listener joins that transaction and erases what Hephaestus wrote from the documents, so a
 * failure rolls the erasure back. The purge of old tombstones and the workspace purge publish nothing: the tombstone
 * already did, and a workspace purge takes the conversations with it.
 *
 * @param documentIds {@code outline_document.id} of each document
 */
public record OutlineDocumentsErasedEvent(long workspaceId, List<Long> documentIds) {
    public OutlineDocumentsErasedEvent {
        documentIds = List.copyOf(documentIds);
    }
}
