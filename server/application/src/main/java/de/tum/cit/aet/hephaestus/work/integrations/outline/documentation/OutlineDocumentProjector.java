package de.tum.cit.aet.hephaestus.work.integrations.outline.documentation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlineIdentityResolver;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads one approved document for a saved case and records every writer of the copy. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class OutlineDocumentProjector {

    private final OutlineDocumentRepository documents;
    private final OutlineCollectionRepository collections;
    private final Outline sources;
    private final OutlineIdentityResolver identityResolver;
    private final PersonDataCopyRecorder personCopies;
    private final OutlineDocumentPermission permission;

    public Optional<ProjectedDocument> documentById(long workspaceId, long documentId) {
        if (!permission.permits(workspaceId, documentId)) return Optional.empty();
        return sources.active(workspaceId).stream()
                .filter(source -> source.origin() != null && source.serverUrl() != null)
                .flatMap(source -> documents
                        .findByWorkspaceIdAndIdForProjection(workspaceId, source, documentId)
                        .filter(doc -> !doc.isDeleted())
                        .map(doc -> project(doc, source))
                        .stream())
                .findFirst();
    }

    private ProjectedDocument project(OutlineDocument doc, Server source) {
        String origin = Objects.requireNonNull(source.origin());
        var subjects = new LinkedHashSet<String>();
        if (doc.getCreatedBySubject() != null) subjects.add(doc.getCreatedBySubject());
        if (doc.getUpdatedBySubject() != null) subjects.add(doc.getUpdatedBySubject());
        subjects.addAll(doc.getCollaboratorSubjects());
        for (var subject : subjects) {
            if (!subject.isBlank())
                personCopies.recordWriter(new PersonCopyIdentity("OUTLINE", origin, subject, source.teamId()));
        }
        var collection = collections.findByWorkspaceIdAndConnectionIdAndCollectionId(
                doc.getWorkspaceId(), doc.getConnectionId(), doc.getCollectionId());
        var creator = account(source, doc.getCreatedBySubject());
        var editor = Objects.equals(doc.getCreatedBySubject(), doc.getUpdatedBySubject())
                ? creator
                : account(source, doc.getUpdatedBySubject());
        return new ProjectedDocument(
                doc.getId(),
                doc.getDocumentId(),
                doc.getBodyMarkdown(),
                doc.getOutlineCreatedAt(),
                doc.getOutlineUpdatedAt(),
                doc.getCreatedByName(),
                creator,
                doc.getUpdatedByName(),
                editor,
                collection.map(OutlineCollection::getName).orElse(null));
    }

    private @Nullable Long account(Server source, @Nullable String subject) {
        if (subject == null || subject.isBlank()) return null;
        return identityResolver
                .resolveAccountId(
                        source.workspaceId(), Objects.requireNonNull(source.serverUrl()), source.teamId(), subject)
                .orElse(null);
    }

    public record ProjectedDocument(
            long mirrorId,
            String documentId,
            @Nullable String bodyMarkdown,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable String createdByName,
            @Nullable Long createdByAccountId,
            @Nullable String updatedByName,
            @Nullable Long updatedByAccountId,
            @Nullable String collectionName) {}
}
