package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineMirrorRetentionService {

    private final OutlineMirrorWriter mirrorWriter;

    /**
     * Drop everything person- or content-bearing: the body, its hash, and the author/collaborator
     * fields share the same PII posture — a document that no longer exists upstream keeps only its
     * structural marker. A dated deletion cannot erase a document that advanced while its provider read was in
     * flight.
     *
     * @param existing the caller's diff map to keep current, or {@code null} when the caller holds none
     * @return whether the row is now a tombstone
     */
    public boolean tombstone(
            Access grant,
            String documentId,
            Instant now,
            @Nullable Map<String, OutlineDocumentSnapshot> existing,
            @Nullable Instant sourceUpdatedAt,
            EventSteps attempt) {
        // A refusal or an unpublished draft can have no timestamp. A later publication must survive
        // even if the provider returns no version to compare with the current row.
        var observed = existing == null ? null : existing.get(documentId);
        var written = mirrorWriter.updateDocument(
                grant,
                documentId,
                null,
                doc -> {
                    if (observed != null
                            && (!Objects.equals(observed.id(), doc.getId())
                                    || !Objects.equals(observed.version(), doc.getVersion()))) return;
                    clear(doc, now, sourceUpdatedAt);
                },
                attempt);
        if (written == null) return false;
        if (existing != null) existing.put(documentId, written);
        return written.isDeleted();
    }

    /**
     * Applies a deletion that Outline reported. It asks Outline nothing, so it also runs while the workspace is suspended
     * or Outline refuses the key. A copy of a document that is newer than the deletion of the document stays.
     */
    public void applyDeletion(Removal deletion, EventSteps attempt) {
        var cleanup = new Cleanup(deletion, deletion.id(), null);
        if (deletion.type() == Resource.DOCUMENT) {
            mirrorWriter.endEvents(cleanup, attempt);
            mirrorWriter.clearDocument(deletion, attempt);
            return;
        }
        clearDeletedCollection(cleanup, attempt);
    }

    /**
     * Clears each document of a collection that Outline deleted. Outline cannot restore a collection, so no copy is too
     * new for this. The mark and the documents are one transaction.
     */
    void clearDeletedCollection(Cleanup cleanup, EventSteps attempt) {
        if (mirrorWriter.markCollectionDeleted(cleanup, attempt)) mirrorWriter.endEvents(cleanup, attempt);
    }

    /** A sweep follows one local registration. A proved delivery names the resource in Outline. */
    record Cleanup(Delivery proof, String id, @Nullable Long registrationId) {
        Cleanup(Access grant, OutlineCollection row) {
            this(grant, row.getCollectionId(), Objects.requireNonNull(row.getId()));
        }
    }

    static void clear(OutlineDocument doc, Instant now, @Nullable Instant sourceUpdatedAt) {
        if (sourceUpdatedAt != null && ProviderStateVersion.isOlder(sourceUpdatedAt, doc.getOutlineUpdatedAt())) return;
        if (sourceUpdatedAt != null) doc.setOutlineUpdatedAt(sourceUpdatedAt);
        doc.withdrawListing();
        doc.setDeletedAt(now);
        doc.setOutlineRevision(null);
        doc.setPublishedAt(null);
        doc.setBodyMarkdown(null);
        doc.setTitle(null);
        doc.setSlug(null);
        doc.setCollectionSlug(null);
        doc.setParentDocumentId(null);
        doc.setArchivedAt(null);
        doc.setOutlineCreatedAt(null);
        doc.setLastMaterializedAt(null);
        doc.setContentHash(null);
        doc.setCreatedBySubject(null);
        doc.setCreatedByName(null);
        doc.setUpdatedBySubject(null);
        doc.setUpdatedByName(null);
        doc.getCollaboratorSubjects().clear();
    }
}
