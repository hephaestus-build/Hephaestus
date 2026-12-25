package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineNavigationNode;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** What a connection reads from Outline. The caller names the grant and never sees the key. */
public interface OutlineContentClient {
    List<OutlineCollectionModel> listCollections(Grant grant, PageReader pages);

    List<OutlineCollectionModel> listCollections(Grant grant, int maxPages);

    List<OutlineNavigationNode> listCollectionDocuments(Grant grant, String collectionId);

    List<OutlineDocumentModel> listDocuments(Grant grant, String collectionId, PageReader pages);

    Optional<OutlineDocumentModel> getDocumentInfo(Grant grant, String documentId);

    /** Like {@link #getDocumentInfo}, but also empty when Outline refuses this document to the key. */
    Optional<OutlineDocumentModel> findReadableDocument(Grant grant, String documentId);

    /**
     * Whether Outline says that the collection does not exist any more. {@code false} when it exists, or when Outline
     * does not let the key see it. Outline before 0.86 gives the second answer for a deleted collection too.
     */
    boolean isCollectionDeleted(Grant grant, String collectionId);

    List<OutlineDocumentModel> listArchivedDocuments(Grant grant, String collectionId, PageReader pages);

    @Nullable
    String exportDocument(Grant grant, String documentId);

    /** What this server last said about a limit. Empty until it refuses a call, because it sends no count before that. */
    Optional<RateLimitSnapshot> latestLimit(String serverUrl);

    /** Reads each page of a list, so that a caller can wait for a limit and ask for the same page again. */
    interface PageReader {
        <T extends @Nullable Object> T read(Supplier<T> page);
    }
}
