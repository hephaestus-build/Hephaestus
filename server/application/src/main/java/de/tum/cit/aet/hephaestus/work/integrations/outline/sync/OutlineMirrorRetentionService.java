package de.tum.cit.aet.hephaestus.work.integrations.outline.sync;

import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Delivery;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Removal;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Resource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.Map;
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
        // A caller that passes a version read Outline first, and it is the version of our own copy. So an equal version
        // clears here, and only a copy that changed since that read stays.
        var written =
                mirrorWriter.updateDocument(grant, documentId, null, doc -> clear(doc, now, sourceUpdatedAt), attempt);
        if (written == null) return false;
        if (existing != null) existing.put(documentId, written);
        return written.isDeleted();
    }

    /**
     * Applies a deletion that Outline reported. It asks Outline nothing, so it also runs while the workspace is suspended
     * or Outline refuses the key. A copy of a document that is newer than the deletion of the document stays.
     */
    public void applyDeletion(Removal deletion, EventSteps attempt) {
        if (deletion.type() == Resource.DOCUMENT) {
            mirrorWriter.endEvents(deletion, Resource.DOCUMENT, deletion.id(), attempt);
            mirrorWriter.clearDocument(deletion, attempt);
            return;
        }
        clearDeletedCollection(deletion, deletion.id(), attempt);
    }

    /**
     * Clears each document of a collection that Outline deleted. Outline cannot restore a collection, so no copy is too
     * new for this. The mark and the documents are one transaction.
     */
    public void clearDeletedCollection(Delivery proof, String collectionId, EventSteps attempt) {
        if (!mirrorWriter.markCollectionDeleted(proof, collectionId, attempt)) return;
        mirrorWriter.endEvents(proof, Resource.COLLECTION, collectionId, attempt);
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
        doc.setCollaboratorSubjects(null);
    }
}
