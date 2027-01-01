package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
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
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentItemSource implements ItemWriterSource, ItemSourceAccess {
    private final OutlineDocumentRepository documents;
    private final OutlineDocumentProjector projection;
    private final DocumentContentSource content;
    private final ObjectMapper mapper;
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

    @Override
    public JsonNode record(ItemSnapshot pinned, Map<String, byte[]> capturedFiles) {
        var integration = pinned.integration();
        if (!supports(pinned.item())
                || integration == null
                || !IntegrationKind.OUTLINE.equals(integration.kind())
                || pinned.item().workspaceId() != integration.workspaceId()
                || !Objects.equals(pinned.item().connectionId(), integration.connectionId()))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Captured document source does not match the pinned item");
        byte[] bytes = capturedFiles.get(DocumentContentSource.METADATA_KEY);
        if (bytes == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Captured document record is unavailable");
        try {
            JsonNode record = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(bytes);
            if (!record.isObject())
                throw new ItemCaptureException(
                        ItemCaptureCode.SOURCE_NOT_READY, "Captured document record must be an object");
            if (!Long.toString(pinned.item().itemId()).equals(record.path("id").asString())
                    || !Objects.requireNonNull(pinned.item().connectionId())
                            .toString()
                            .equals(record.path("connectionId").asString()))
                throw new ItemCaptureException(ItemCaptureCode.STORED_RECORD_INVALID, "Wrong document record");
            return record;
        } catch (JacksonException failure) {
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_NOT_READY, "Captured document record is invalid", failure);
        }
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        var integration = pinned.integration();
        if (!supports(pinned.item())
                || integration == null
                || !IntegrationKind.OUTLINE.equals(integration.kind())
                || pinned.item().workspaceId() != integration.workspaceId()
                || !Objects.equals(pinned.item().connectionId(), integration.connectionId()))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Document source does not match the pinned item");
        if (!request.sources().contains(DocumentContentSource.SOURCE))
            return content.capture(request, pinned.version(), null, new byte[0], null, SourceAbsenceReason.NOT_FOUND);
        Long mirrorId = documents.mirrorId(pinned.item());
        if (mirrorId == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Document source id is required");
        if (!owns(pinned.item(), mirrorId) || !permission.permits(pinned.item().workspaceId(), mirrorId))
            return withheld(SourceAbsenceReason.ACCESS_NOT_PERMITTED);
        var readable = readable(pinned.item(), mirrorId);
        if (readable.isEmpty()) {
            return documents.existsByWorkspaceIdAndId(pinned.item().workspaceId(), mirrorId)
                    ? withheld(SourceAbsenceReason.ACCESS_NOT_PERMITTED)
                    : CaptureContribution.unavailable(
                            Set.of(DocumentContentSource.SOURCE), SourceAbsenceReason.NOT_FOUND);
        }
        var doc = readable.get();
        if (doc.isDeleted())
            return CaptureContribution.unavailable(Set.of(DocumentContentSource.SOURCE), SourceAbsenceReason.NOT_FOUND);
        if (!snapshot(pinned.item(), doc).version().equals(pinned.version())
                || !snapshot(pinned.item(), doc).roles().equals(pinned.roles()))
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Document version changed");
        var projected = projection
                .documentById(pinned.item().workspaceId(), mirrorId)
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "Document evidence is withheld"));
        if (projected.mirrorId() != mirrorId || !doc.getDocumentId().equals(projected.documentId()))
            return withheld(SourceAbsenceReason.ACCESS_NOT_PERMITTED);
        var metadata = mapper.createObjectNode();
        metadata.put("id", Long.toString(pinned.item().itemId()));
        metadata.put("connectionId", Long.toString(doc.getConnectionId()));
        metadata.put("title", doc.getTitle());
        metadata.put("documentId", doc.getDocumentId());
        metadata.put("collectionId", doc.getCollectionId());
        if (doc.getOutlineRevision() != null) metadata.put("revision", doc.getOutlineRevision());
        metadata.put("collection", projected.collectionName());
        metadata.put("collectionSlug", doc.getCollectionSlug());
        metadata.put("slug", doc.getSlug());
        metadata.put("createdBy", projected.createdByName());
        metadata.put(
                "createdByAccountId",
                projected.createdByAccountId() == null
                        ? null
                        : projected.createdByAccountId().toString());
        metadata.put("updatedBy", projected.updatedByName());
        metadata.put(
                "updatedByAccountId",
                projected.updatedByAccountId() == null
                        ? null
                        : projected.updatedByAccountId().toString());
        metadata.put(
                "createdAt",
                projected.createdAt() == null ? null : projected.createdAt().toString());
        metadata.put(
                "updatedAt",
                projected.updatedAt() == null ? null : projected.updatedAt().toString());
        metadata.put("archived", doc.getArchivedAt() != null);
        return content.capture(
                request,
                pinned.version(),
                projected.bodyMarkdown(),
                mapper.writeValueAsBytes(metadata),
                doc.getOutlineUpdatedAt(),
                SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE);
    }

    private static CaptureContribution withheld(SourceAbsenceReason reason) {
        return new CaptureContribution(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(DocumentContentSource.SOURCE, new SourceCaptureState.Redacted(reason)),
                Map.of(),
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of());
    }
}
