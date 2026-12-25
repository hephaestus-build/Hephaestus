package de.tum.cit.aet.hephaestus.connections.provider.outline;

/**
 * What a stored Outline event keeps about its document and collection, beside the content. So a deletion ends the events
 * that still wait. A deletion itself has none of them: a person can restore a document and delete it again, and the older
 * deletion must not end the newer one.
 */
public interface OutlineEventResources {
    /** The document that an event is about. */
    static String document(String id) {
        return "document:" + id;
    }

    /** The collection that an event is about, or that holds its document. */
    static String collection(String id) {
        return "collection:" + id;
    }
}
