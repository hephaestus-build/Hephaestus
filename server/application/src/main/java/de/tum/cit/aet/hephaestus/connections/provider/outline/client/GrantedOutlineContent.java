package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletionCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineNavigationNode;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads with the key of the grant, and tells the connection whether Outline accepted that key. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
class GrantedOutlineContent implements OutlineContentClient, OutlineDeletionCheck {
    private final OutlineKeys keys;
    private final OutlineApiClient client;
    private final OutlineLimits limits;

    @Override
    public List<OutlineCollectionModel> listCollections(DocumentGrant grant, PageReader pages) {
        return read(grant, key -> client.listCollections(grant.serverUrl(), key, pages));
    }

    @Override
    public List<OutlineCollectionModel> listCollections(DocumentGrant grant, int maxPages) {
        return read(grant, key -> client.listCollections(grant.serverUrl(), key, maxPages));
    }

    @Override
    public List<OutlineNavigationNode> listCollectionDocuments(DocumentGrant grant, String collectionId) {
        return read(grant, key -> client.listCollectionDocuments(grant.serverUrl(), key, collectionId));
    }

    @Override
    public List<OutlineDocumentModel> listDocuments(DocumentGrant grant, String collectionId, PageReader pages) {
        return read(grant, key -> client.listDocuments(grant.serverUrl(), key, collectionId, pages));
    }

    @Override
    public Optional<OutlineDocumentModel> getDocumentInfo(DocumentGrant grant, String documentId) {
        return read(grant, key -> client.getDocumentInfo(grant.serverUrl(), key, documentId));
    }

    @Override
    public Optional<OutlineDocumentModel> findReadableDocument(DocumentGrant grant, String documentId) {
        return read(grant, key -> client.findReadableDocument(grant.serverUrl(), key, documentId));
    }

    @Override
    public boolean isCollectionDeleted(DocumentGrant grant, String collectionId) {
        return read(grant, key -> client.isCollectionDeleted(grant.serverUrl(), key, collectionId));
    }

    @Override
    public List<OutlineDocumentModel> listArchivedDocuments(
            DocumentGrant grant, String collectionId, PageReader pages) {
        return read(grant, key -> client.listArchivedDocuments(grant.serverUrl(), key, collectionId, pages));
    }

    @Override
    public @Nullable String exportDocument(DocumentGrant grant, String documentId) {
        return read(grant, key -> client.exportDocument(grant.serverUrl(), key, documentId));
    }

    @Override
    public Optional<RateLimitSnapshot> latestLimit(String serverUrl) {
        return limits.latest(serverUrl);
    }

    private <T extends @Nullable Object> T read(DocumentGrant grant, Function<String, T> request) {
        return OutlineKeys.Attempt.call(keys, grant, () -> {
            var key = keys.keyOf(grant)
                    .orElseThrow(() ->
                            new EntityNotFoundException("Outline connection", Long.toString(grant.workspaceId())));
            return request.apply(key.token());
        });
    }
}
