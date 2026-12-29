package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineNavigationNode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** What a connection reads from Outline. The caller names the grant and never sees the key. */
public interface OutlineContentClient {
    List<OutlineCollectionModel> listCollections(DocumentGrant grant, PageReader pages);

    List<OutlineCollectionModel> listCollections(DocumentGrant grant, int maxPages);

    List<OutlineNavigationNode> listCollectionDocuments(DocumentGrant grant, String collectionId);

    List<OutlineDocumentModel> listDocuments(DocumentGrant grant, String collectionId, PageReader pages);

    Optional<OutlineDocumentModel> getDocumentInfo(DocumentGrant grant, String documentId);

    List<OutlineDocumentModel> listArchivedDocuments(DocumentGrant grant, String collectionId, PageReader pages);

    @Nullable
    String exportDocument(DocumentGrant grant, String documentId);

    /** What this server last said about a limit. Empty until it refuses a call, because it sends no count before that. */
    Optional<RateLimitSnapshot> latestLimit(String serverUrl);

    /** Reads each page of a list, so that a caller can wait for a limit and ask for the same page again. */
    interface PageReader {
        <T extends @Nullable Object> T read(Supplier<T> page);
    }

    /** Work's access to the subscription of a proved Outline delivery. */
    interface Deliveries {
        Optional<DocumentGrant> grant(Event.Connection connection);

        Optional<Removal> removal(Event.Connection connection);

        void requireCurrent(DocumentGrant grant);

        /** A dated removal can use the stored account without a credential. */
        record Removal(
                WorkspaceConnectionRef source,
                OutlineEventType type,
                String id,
                @Nullable Instant at) {}
    }
}
