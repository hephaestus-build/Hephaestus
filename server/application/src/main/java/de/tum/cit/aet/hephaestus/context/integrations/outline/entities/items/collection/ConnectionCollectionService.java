package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections.Source;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.ConnectionCollectionDetailDTO.CollectionEndingDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.IncludeCollectionsRequestDTO.CollectionToIncludeDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.IncludedCollectionsDTO.IncludedCollectionDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What one Outline connection includes. It opens no transaction, because a change asks Outline first.
 * {@link OutlineCollectionAdminService} owns the changes.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class ConnectionCollectionService {
    private final SyncConnections connections;
    private final OutlineCollectionAdminService admin;
    private final OutlineCollectionRepository collections;

    public ConnectionCollectionListDTO list(long workspaceId, long connectionId) {
        boolean active = isActive(source(workspaceId, connectionId));
        return new ConnectionCollectionListDTO(
                collections.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                        .map(row -> ConnectionCollectionDTO.from(row, active))
                        .toList());
    }

    public ConnectionCollectionDetailDTO one(long workspaceId, long connectionId, String nativeId) {
        var source = source(workspaceId, connectionId);
        return new ConnectionCollectionDetailDTO(
                ConnectionCollectionDTO.from(require(workspaceId, connectionId, nativeId), isActive(source)),
                new CollectionEndingDTO(List.of("outline.document"), List.of("The documents stay in Outline.")));
    }

    public AvailableCollectionsDTO available(long workspaceId, long connectionId, @Nullable String query) {
        requireActive(workspaceId, connectionId);
        var words = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return new AvailableCollectionsDTO(admin.listAvailable(workspaceId, connectionId).stream()
                .filter(candidate -> candidate.name().toLowerCase(Locale.ROOT).contains(words))
                .toList());
    }

    /**
     * A collection that Outline does not show is refused alone. If Outline does not answer, the request fails and
     * includes nothing.
     */
    public IncludedCollectionsDTO include(long workspaceId, long connectionId, List<CollectionToIncludeDTO> wanted) {
        requireActive(workspaceId, connectionId);
        var nativeIds = wanted.stream().map(CollectionToIncludeDTO::nativeId).toList();
        admin.register(workspaceId, connectionId, nativeIds);
        return new IncludedCollectionsDTO(nativeIds.stream()
                .map(nativeId -> find(workspaceId, connectionId, nativeId)
                        .map(row -> new IncludedCollectionDTO(nativeId, ConnectionCollectionDTO.from(row, true), null))
                        .orElseGet(() -> new IncludedCollectionDTO(
                                nativeId, null, "This connection cannot read a collection with this ID in Outline.")))
                .toList());
    }

    public ConnectionCollectionDTO pause(long workspaceId, long connectionId, String nativeId, boolean paused) {
        requireActive(workspaceId, connectionId);
        admin.updateState(workspaceId, connectionId, nativeId, paused ? MirrorState.PAUSED : MirrorState.ENABLED);
        return ConnectionCollectionDTO.from(require(workspaceId, connectionId, nativeId), true);
    }

    /** A repeated end is answered like the first one, because the removal is recorded. */
    public void end(long workspaceId, long connectionId, String nativeId, String version) {
        requireActive(workspaceId, connectionId);
        admin.delete(workspaceId, connectionId, nativeId, version);
    }

    private Source source(long workspaceId, long connectionId) {
        return connections
                .findForSync(workspaceId, connectionId)
                .filter(source -> source.kind().equals(IntegrationKind.OUTLINE))
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", connectionId));
    }

    private static boolean isActive(Source source) {
        return source.state() == ConnectionState.ACTIVE;
    }

    private void requireActive(long workspaceId, long connectionId) {
        if (!isActive(source(workspaceId, connectionId))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This Outline connection is not active. Connect Outline again.");
        }
    }

    private Optional<OutlineCollection> find(long workspaceId, long connectionId, String nativeId) {
        return collections.findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, nativeId);
    }

    private OutlineCollection require(long workspaceId, long connectionId, String nativeId) {
        return find(workspaceId, connectionId, nativeId)
                .orElseThrow(() -> new EntityNotFoundException("Outline collection", nativeId));
    }
}
