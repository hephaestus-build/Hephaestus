package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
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
public class DocumentItemSource implements ItemWriterSource, ItemSourceAccess {
    private final OutlineDocumentRepository documents;
    private final OutlineDocumentProjector projection;
    private final DocumentContentSource content;
    private final ObjectMapper mapper;
    private final OutlineSources connections;
    private final OutlineDocumentPermission permission;

    public DocumentItemSource(
            OutlineDocumentRepository documents,
            OutlineDocumentProjector projection,
            DocumentContentSource content,
            ObjectMapper mapper,
            OutlineSources connections,
            OutlineDocumentPermission permission) {
        this.documents = documents;
        this.projection = projection;
        this.content = content;
        this.mapper = mapper;
        this.connections = connections;
        this.permission = permission;
    }

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(DocumentEvents.DOCUMENT);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        return permitted(item, SourceReadAudience.PROCESSING);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        return permitted(item, Objects.requireNonNull(audience));
    }

    private boolean permitted(ItemRef item, SourceReadAudience audience) {
        if (!supports(item)) return false;
        Long sourceId = item.sourceId();
        if (sourceId == null) return false;
        // Processing keeps the check capture and context use; only the human read asks the typed one.
        return audience == SourceReadAudience.PROCESSING
                ? permission.permits(item.workspaceId(), sourceId)
                : permission.permits(item.workspaceId(), sourceId, audience);
    }

    @Override
    public boolean supports(ItemRef item) {
        return DocumentEvents.DOCUMENT.equals(item.kind()) && item.sourceId() != null;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (ItemRef item : items) {
            if (item.workspaceId() != workspaceId || !supports(item)) continue;
            Long sourceId = item.sourceId();
            if (sourceId == null) continue;
            for (var label : documents.findLabels(workspaceId, List.of(sourceId))) {
                String title = label.getTitle();
                labels.put(
                        item.itemId(),
                        new ItemLabel(
                                item.itemId(),
                                title == null || title.isBlank() ? "Document" : title,
                                title == null || title.isBlank() ? "Document" : title,
                                "document",
                                null,
                                label.getCollectionName(),
                                null,
                                IntegrationKind.OUTLINE));
            }
        }
        return Map.copyOf(labels);
    }

    /**
     * Only Outline's tombstone says a document is gone. A document that is not stored at all left with its collection
     * or connection, and one this server may not read for its people or connection is not visible.
     */
    private long requireStored(ItemRef item) {
        Long sourceId = item.sourceId();
        if (!supports(item) || sourceId == null) throw notAvailable();
        if (!documents.existsByWorkspaceIdAndIdAndDeletedAtIsNull(item.workspaceId(), sourceId)) {
            if (documents.existsByWorkspaceIdAndIdAndDeletedAtIsNotNull(item.workspaceId(), sourceId))
                throw new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Document was removed");
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Document is no longer stored");
        }
        return sourceId;
    }

    /** The permission comes before the content: a refused document answers the same with and without its content. */
    private ItemSnapshot currentSnapshot(ItemRef item) {
        long sourceId = requireStored(item);
        if (!permission.permits(item.workspaceId(), sourceId)) throw notAvailable();
        return readable(item.workspaceId(), sourceId)
                .map(doc -> snapshot(item, doc))
                .orElseThrow(DocumentItemSource::notAvailable);
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public Map<String, String> currentState(ItemRef item) {
        long sourceId = requireStored(item);
        if (documents
                .findAccess(item.workspaceId(), sourceId)
                .flatMap(access -> connections.find(item.workspaceId(), access.connectionId()))
                .filter(OutlineSource::active)
                .isEmpty()) throw notAvailable();
        return state(documents.existsByWorkspaceIdAndIdAndArchivedAtIsNotNull(item.workspaceId(), sourceId));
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

    private Optional<OutlineDocument> readable(long workspaceId, long documentId) {
        return connections.findActive(workspaceId).stream()
                .flatMap(source ->
                        documents.findByWorkspaceIdAndIdForProjection(workspaceId, source, documentId).stream())
                .findFirst();
    }

    private ItemSnapshot snapshot(ItemRef item, OutlineDocument doc) {
        String hash = doc.getContentHash();
        // Erasure and a failed export both leave a live document without content: neither says the document is gone.
        if (hash == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Document content is unavailable");
        var connection = connections
                .find(item.workspaceId(), doc.getConnectionId())
                .filter(OutlineSource::active)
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
                DocumentEvents.version(title, hash, doc.getArchivedAt() != null, doc.getCreatedBySubject()),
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
                || integration.kind() != IntegrationKind.OUTLINE
                || pinned.item().workspaceId() != integration.workspaceId())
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
        if (!DocumentEvents.DOCUMENT.equals(pinned.item().kind())
                || integration == null
                || integration.kind() != IntegrationKind.OUTLINE
                || pinned.item().workspaceId() != integration.workspaceId())
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Document source does not match the pinned item");
        if (!request.sources().contains(DocumentContentSource.SOURCE))
            return content.capture(request, pinned.version(), null, new byte[0], null, SourceAbsenceReason.NOT_FOUND);
        Long sourceId = pinned.item().sourceId();
        if (sourceId == null)
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Document source id is required");
        if (!permission.permits(pinned.item().workspaceId(), sourceId))
            return withheld(SourceAbsenceReason.ACCESS_NOT_PERMITTED);
        var readable = readable(pinned.item().workspaceId(), sourceId);
        if (readable.isEmpty()) {
            return documents.existsByWorkspaceIdAndId(pinned.item().workspaceId(), sourceId)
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
                .documentById(pinned.item().workspaceId(), sourceId)
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "Document evidence is withheld"));
        var metadata = mapper.createObjectNode();
        metadata.put("id", Long.toString(pinned.item().itemId()));
        metadata.put("sourceId", doc.getId().toString());
        metadata.put("title", doc.getTitle());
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
                SourceAbsenceReason.CONTENT_EVICTED);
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
