package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Deletion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Part;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.MirrorRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * Asks Outline about each collection and document that a sync did not find, and removes the ones that are gone. A list
 * without an item does not prove a deletion. {@link OutlineDocumentSyncService} decides when a sweep may run.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class OutlineDeletionSweep {

    private static final Logger log = LoggerFactory.getLogger(OutlineDeletionSweep.class);

    private final OutlineContent outline;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineMirrorRetentionService retention;

    /**
     * Clears the documents of each registered collection that Outline deleted, also of a paused one. The catalog cannot
     * tell a deleted collection from one that the key does not see, so this asks for each that is missing there. One that
     * is marked already is cleared again, also when the catalog has it.
     */
    void clearDeletedCollections(Access grant, Mode mode, Set<String> live, EventSteps attempt) {
        for (OutlineCollection row : collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(grant.workspaceId())) {
            String collectionId = row.getCollectionId();
            if (row.getConnectionId() != grant.connectionId()) continue;
            boolean marked = row.getState() == MirrorState.DELETED;
            if (!marked && live.contains(collectionId)) continue;
            try {
                if (marked || outline.collectionDeleted(grant, collectionId, mode) == Deletion.YES) {
                    retention.clearDeletedCollection(new OutlineMirrorRetentionService.Cleanup(grant, row), attempt);
                }
            } catch (ObjectOptimisticLockingFailureException e) {
                // The other collections still sync, and the next reconcile asks again.
                log.warn(
                        "outline.sync: could not clear a missing collection for workspaceId={}, collectionId={}: {}",
                        grant.workspaceId(),
                        collectionId,
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Tombstones the documents of the collection that {@code listed} does not contain. The caller must pass a complete
     * enumeration.
     *
     * <p>Absence alone does not prove a deletion: the lists are read one after the other, and a document that somebody
     * restores from the archive in between is in none. So Outline is asked for each one, and each answer is applied before
     * the next question, so that a limit does not make the next pass start from the beginning.
     *
     * @return whether it got to the end, and was not cancelled
     */
    boolean tombstoneVanished(
            Access grant,
            Mode mode,
            String collectionId,
            Map<String, OutlineDocumentSnapshot> existing,
            Predicate<String> listed,
            Instant now,
            BooleanSupplier cancelled,
            EventSteps attempt) {
        int tombstoned = 0;
        for (OutlineDocumentSnapshot doc : List.copyOf(existing.values())) {
            String documentId = doc.documentId();
            if (!collectionId.equals(doc.collectionId()) || listed.test(documentId) || doc.isDeleted()) continue;
            if (cancelled.getAsBoolean()) return false;
            var current = MirrorRead.document(outline.text(grant, Part.READABLE_DOCUMENT, documentId, mode))
                    .orElse(null);
            if (current != null && (!documentId.equals(current.id()) || isMirrorable(grant, current))) continue;
            Instant removedAt = current == null ? null : current.removalTime();
            if (retention.tombstone(grant, documentId, now, existing, removedAt, attempt)) tombstoned++;
        }
        if (tombstoned > 0) {
            log.info(
                    "outline.sync: tombstoned {} vanished document(s) in collection {} (workspaceId={})",
                    tombstoned,
                    collectionId,
                    grant.workspaceId());
        }
        return true;
    }

    /** Whether a sync would list the document: it is not deleted, not a draft, and in a collection that is mirrored. */
    private boolean isMirrorable(Access grant, OutlineContent.Document document) {
        return document.deletedAt() == null
                && document.publishedAt() != null
                && document.collectionId() != null
                && collectionRepository
                        .findByWorkspaceIdAndConnectionIdAndCollectionId(
                                grant.workspaceId(), grant.connectionId(), document.collectionId())
                        .filter(OutlineCollection::isEnabled)
                        .isPresent();
    }
}
