package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentItemSource implements ItemWriterSource, ItemSourceAccess {
    private final OutlineDocumentRepository documents;
    private final Outline activeServers;
    private final OutlineDocumentPermission permission;

    @Override
    public Set<ItemKind> kinds() {
        return OutlineDocumentPermission.READS.kinds();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        return permitted(item, purpose, SourceReadAudience.PROCESSING);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        return permitted(item, purpose, Objects.requireNonNull(audience));
    }

    private boolean permitted(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        if (!supports(item)) return false;
        Long mirrorId = documents.mirrorId(item);
        if (mirrorId == null || !owns(item, mirrorId)) return false;
        // Processing keeps the check capture and context use; only the human read asks the typed one.
        boolean allowed = audience == SourceReadAudience.PROCESSING
                ? permission.permits(item.workspaceId(), mirrorId)
                : permission.permits(item.workspaceId(), mirrorId, audience);
        return allowed
                && (purpose != SourceUsePurpose.CONVERSATIONAL_MENTORING
                        || documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(item.workspaceId(), mirrorId));
    }

    @Override
    public boolean supports(ItemRef item) {
        return item.connectionId() != null
                && IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                && OutlineDocumentPermission.READS
                        .shape(item, ItemReadRule.Kind.DOCUMENT)
                        .isEmpty();
    }

    private boolean owns(ItemRef item, long mirrorId) {
        return documents
                .findAccess(item.workspaceId(), mirrorId)
                .filter(row -> row.workspaceId() == item.workspaceId()
                        && row.id() == mirrorId
                        && Objects.equals(row.connectionId(), item.connectionId()))
                .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        record Document(long connectionId, long mirrorId) {}
        var ids = new HashMap<Document, Long>();
        var selected = items.stream()
                .filter(item -> item.workspaceId() == workspaceId && supports(item))
                .collect(Collectors.toSet());
        if (selected.isEmpty()) return Map.of();
        for (var row : documents.bindings(
                workspaceId, selected.stream().map(ItemRef::itemId).toArray(Long[]::new))) {
            if (selected.contains(new ItemRef(workspaceId, row.itemId(), DocumentEvents.DOCUMENT, row.connectionId())))
                ids.put(new Document(row.connectionId(), row.id()), row.itemId());
        }
        if (ids.isEmpty()) return Map.of();
        Map<Long, String> origins = new HashMap<>();
        for (var server : activeServers.active(workspaceId)) {
            if (server.serverUrl() != null) origins.put(server.connectionId(), server.serverUrl());
        }
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (var label : documents.findLabels(
                workspaceId, ids.keySet().stream().map(Document::mirrorId).toList())) {
            Long id = ids.get(new Document(label.getConnectionId(), label.getId()));
            if (id == null) continue;
            var title = label.getTitle();
            var name = title == null || title.isBlank() ? "Document" : title;
            labels.put(
                    id,
                    new ItemLabel(
                            id,
                            name,
                            name,
                            "document",
                            null,
                            label.getCollectionName(),
                            OutlineLinks.document(origins.get(label.getConnectionId()), label.getSlug()),
                            IntegrationKind.OUTLINE));
        }
        return Map.copyOf(labels);
    }

    /**
     * Only Outline's tombstone says a document is gone. A document that is not stored at all left with its collection
     * or connection, and one this server may not read for its people or connection is not visible.
     */
    private long requireStored(ItemRef item) {
        Long mirrorId = documents.mirrorId(item);
        if (!supports(item) || mirrorId == null || !owns(item, mirrorId)) throw notAvailable();
        if (!documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(item.workspaceId(), mirrorId)) {
            if (documents.existsByWorkspaceIdAndIdAndDeletedAtIsNotNull(item.workspaceId(), mirrorId))
                throw new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Document was removed");
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Document is no longer stored");
        }
        return mirrorId;
    }

    /** A terminal state has no current listing. Its metadata can end a waiting Review without a content read. */
    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public Optional<ItemVersion> currentVersion(ItemRef item) {
        long mirrorId = requireStored(item);
        var snapshot = documents
                .snapshot(item.workspaceId(), Objects.requireNonNull(item.connectionId()), mirrorId)
                .filter(row -> !row.isDeleted())
                .orElseThrow(DocumentItemSource::notAvailable);
        if (snapshot.archivedAt() == null && !permission.permits(item.workspaceId(), mirrorId)) throw notAvailable();
        var hash = snapshot.contentHash();
        if (hash == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Document content is unavailable");
        return Optional.of(snapshot.itemVersion(hash));
    }

    /** The permission comes before the content: a refused document answers the same with and without its content. */
    private ItemSnapshot currentSnapshot(ItemRef item) {
        long mirrorId = requireStored(item);
        if (!permission.permits(item.workspaceId(), mirrorId)) throw notAvailable();
        return readable(item, mirrorId).map(doc -> snapshot(item, doc)).orElseThrow(DocumentItemSource::notAvailable);
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public Map<String, String> currentState(ItemRef item) {
        long mirrorId = requireStored(item);
        if (documents
                .findAccess(item.workspaceId(), mirrorId)
                .flatMap(access -> activeServers.recorded(item.workspaceId(), access.connectionId()))
                .filter(Outline.Server::active)
                .isEmpty()) throw notAvailable();
        return state(documents.existsByWorkspaceIdAndIdAndArchivedAtIsNotNull(item.workspaceId(), mirrorId));
    }

    private static Map<String, String> state(boolean archived) {
        return Map.of("state", archived ? "ARCHIVED" : "ACTIVE");
    }

    /** A document has one writer: the person who created it. It is not available, as when that person chose No AI. */
    @Override
    public boolean hasOtherWriters(ItemSnapshot pinned, Set<PersonIdentity> writers) {
        throw notAvailable();
    }

    private static ItemCaptureException notAvailable() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Document is not available");
    }

    private Optional<OutlineDocument> readable(ItemRef item, long documentId) {
        long workspaceId = item.workspaceId();
        return activeServers.active(workspaceId).stream()
                .filter(source -> source.active() && Objects.equals(item.connectionId(), source.connectionId()))
                .flatMap(source ->
                        documents.findByWorkspaceIdAndIdForProjection(workspaceId, source, documentId).stream())
                .filter(doc -> doc.getWorkspaceId() == workspaceId
                        && doc.getId() == documentId
                        && Objects.equals(doc.getConnectionId(), item.connectionId())
                        && !doc.getDocumentId().isBlank())
                .findFirst();
    }

    private ItemSnapshot snapshot(ItemRef item, OutlineDocument doc) {
        String hash = doc.getContentHash();
        // A live row from before the export check can have no content. It does not prove a deletion.
        if (hash == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Document content is unavailable");
        var connection = activeServers
                .recorded(item.workspaceId(), doc.getConnectionId())
                .filter(Outline.Server::active)
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.ITEM_NOT_VISIBLE, "Outline is not connected for this document"));
        var roles = permission.identities(item.workspaceId(), doc.getId()).stream()
                .filter(identity -> identity.subject().equals(doc.getCreatedBySubject()))
                .map(identity -> new RoleHolder(AboutRole.AUTHOR, identity, true, false))
                .distinct()
                .toList();
        String title = doc.getTitle();
        return new ItemSnapshot(
                item,
                OutlineDocumentSnapshot.of(doc).itemVersion(hash),
                new WorkspaceConnectionRef(
                        IntegrationKind.OUTLINE, item.workspaceId(), connection.teamId(), doc.getConnectionId()),
                state(doc.getArchivedAt() != null),
                roles,
                new ItemLabel(
                        item.itemId(),
                        title == null || title.isBlank() ? "Document" : title,
                        title == null || title.isBlank() ? "Document" : title,
                        "document",
                        null,
                        documents.findLabels(item.workspaceId(), List.of(doc.getId())).stream()
                                .map(OutlineDocumentRepository.DocumentLabel::getCollectionName)
                                .filter(Objects::nonNull)
                                .findFirst()
                                .orElse(null),
                        null,
                        IntegrationKind.OUTLINE));
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        ItemSnapshot pinned = currentSnapshot(item);
        if (requested != null && !requested.equals(pinned.version()))
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Document version changed");
        return pinned;
    }
}
