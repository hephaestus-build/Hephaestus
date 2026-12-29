package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import java.util.Optional;

/**
 * Asks Outline about one item that its lists did not contain or that an event names. Neither proves alone that the item
 * is gone.
 */
public interface OutlineDeletionCheck {
    /** The document, also when it is archived or in the trash. Empty when Outline does not know it or refuses it to the key. */
    Optional<OutlineDocumentModel> findReadableDocument(DocumentGrant grant, String documentId);

    /**
     * Whether Outline says that the collection does not exist any more. {@code false} when it exists, or when Outline
     * does not let the key see it. Outline before 0.85 gives the second answer for a deleted collection too.
     */
    boolean isCollectionDeleted(DocumentGrant grant, String collectionId);
}
