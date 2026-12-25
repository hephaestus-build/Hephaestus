package de.tum.cit.aet.hephaestus.connections.provider.outline;

/**
 * What a stored Outline event keeps about its document and collection, beside the content. So a deletion ends the events
 * that still wait. A deletion itself has none of them: a person can restore a document and delete it again, and the older
 * deletion must not end the newer one. Stored rows carry these names, so they stay.
 */
public interface OutlineEventHeaders {
    /** The document that an event is about. */
    String DOCUMENT = "Hephaestus-Outline-Document";

    /** The collection that an event is about, or that holds its document. */
    String COLLECTION = "Hephaestus-Outline-Collection";
}
