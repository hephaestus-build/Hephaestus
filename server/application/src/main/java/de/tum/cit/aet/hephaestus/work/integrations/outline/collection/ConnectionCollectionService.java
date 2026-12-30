package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections.Source;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.collection.AvailableCollectionsDTO.AvailableCollectionDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.collection.ConnectionCollectionDetailDTO.CollectionEndingDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.collection.IncludeCollectionsRequestDTO.CollectionToIncludeDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.collection.IncludedCollectionsDTO.IncludedCollectionDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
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
        return new AvailableCollectionsDTO(admin.listCandidates(workspaceId).stream()
                .filter(candidate -> !candidate.alreadyMirrored())
                .map(candidate -> new AvailableCollectionDTO(
                        candidate.collectionId(),
                        Objects.requireNonNullElse(candidate.name(), candidate.collectionId())))
                .filter(candidate -> candidate.name().toLowerCase(Locale.ROOT).contains(words))
                .toList());
    }

    /**
     * A collection that Outline does not show is refused alone. If Outline does not answer, the request fails. Then the
     * collections before it stay included, and a repeated request goes on after them.
     */
    public IncludedCollectionsDTO include(long workspaceId, long connectionId, List<CollectionToIncludeDTO> wanted) {
        requireActive(workspaceId, connectionId);
        return new IncludedCollectionsDTO(wanted.stream()
                .map(collection -> include(workspaceId, connectionId, collection.nativeId()))
                .toList());
    }

    private IncludedCollectionDTO include(long workspaceId, long connectionId, String nativeId) {
        try {
            admin.register(workspaceId, nativeId);
        } catch (UnknownOutlineCollectionException unknown) {
            return refused(nativeId);
        }
        return find(workspaceId, connectionId, nativeId)
                .map(row -> new IncludedCollectionDTO(nativeId, ConnectionCollectionDTO.from(row, true), null))
                // Another admin can have ended it since.
                .orElseGet(() -> refused(nativeId));
    }

    private static IncludedCollectionDTO refused(String nativeId) {
        return new IncludedCollectionDTO(
                nativeId, null, "This connection cannot read a collection with this ID in Outline.");
    }

    public ConnectionCollectionDTO pause(long workspaceId, long connectionId, String nativeId, boolean paused) {
        requireActive(workspaceId, connectionId);
        admin.updateState(workspaceId, nativeId, paused ? MirrorState.PAUSED : MirrorState.ENABLED);
        return ConnectionCollectionDTO.from(require(workspaceId, connectionId, nativeId), true);
    }

    /** A repeated end is answered like the first one, because the removal is recorded. */
    public void end(long workspaceId, long connectionId, String nativeId, String version) {
        requireActive(workspaceId, connectionId);
        var row = find(workspaceId, connectionId, nativeId);
        if (row.isPresent() && !Long.toString(row.get().getId()).equals(version)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This collection was ended and included again after the list was loaded. Reload and try again.");
        }
        admin.delete(workspaceId, nativeId);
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
