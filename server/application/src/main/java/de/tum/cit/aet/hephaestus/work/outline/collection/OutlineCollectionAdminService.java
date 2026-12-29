package de.tum.cit.aet.hephaestus.work.outline.collection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Admin control plane for the mirrored-collection registry. Owns every repository touch for the
 * collection admin surface (the controller stays thin per the {@code controllersDoNotAccessRepositories}
 * arch rule) and resolves the workspace's ACTIVE Outline connection up front so every operation 404s
 * cleanly when the integration is not connected.
 *
 * <p>Deliberately not transactional around live Outline calls so no pooled connection is held across
 * the wire.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineCollectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(OutlineCollectionAdminService.class);

    /** The candidates proxy answers a picker on the request thread, so it stays bounded (5 × 100 collections). */
    private static final int CANDIDATES_MAX_PAGES = 5;

    /** Matches {@code outline_collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final DocumentRequests access;
    private final ConnectionLocks locks;
    private final TransactionOperations transactions;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineDocumentErasure documentErasure;
    private final OutlineContentClient outlineApiClient;
    private final SyncRuns syncRuns;
    private final ApplicationEventPublisher eventPublisher;

    private final PrivacyJournal journal;

    public OutlineCollectionAdminService(
            DocumentRequests access,
            ConnectionLocks locks,
            TransactionOperations transactions,
            OutlineCollectionRepository collectionRepository,
            OutlineDocumentRepository documentRepository,
            OutlineDocumentErasure documentErasure,
            OutlineContentClient outlineApiClient,
            SyncRuns syncRuns,
            ApplicationEventPublisher eventPublisher,
            PrivacyJournal journal) {
        this.journal = journal;
        this.access = access;
        this.locks = locks;
        this.transactions = transactions;
        this.collectionRepository = collectionRepository;
        this.documentRepository = documentRepository;
        this.documentErasure = documentErasure;
        this.outlineApiClient = outlineApiClient;
        this.syncRuns = syncRuns;
        this.eventPublisher = eventPublisher;
    }

    /** Whether a registration created the row (201) or hit an existing one (idempotent 200). */
    public record RegistrationOutcome(boolean created, OutlineCollectionDTO collection) {}

    /** The registered collections of the workspace's install, ordered by registration time. */
    public List<OutlineCollectionDTO> listCollections(long workspaceId) {
        DocumentGrant grant = access.require(workspaceId);
        Map<String, Long> liveCounts = liveCountsByCollection(grant);
        return registeredRows(grant).stream()
                .map(row -> OutlineCollectionDTO.from(row, liveCounts.getOrDefault(row.getCollectionId(), 0L)))
                .toList();
    }

    /**
     * Live proxy to {@code collections.list}: every collection the token can see, flagged with whether it is
     * already mirrored. Doubles as the connectivity probe — unreachable surfaces as 502, throttled as 503.
     */
    public List<OutlineCollectionCandidateDTO> listCandidates(long workspaceId) {
        DocumentGrant grant = access.require(workspaceId);
        Set<String> mirrored = registeredRows(grant).stream()
                .map(OutlineCollection::getCollectionId)
                .collect(Collectors.toSet());
        return outlineApiClient.listCollections(grant, CANDIDATES_MAX_PAGES).stream()
                .filter(c -> c.getId() != null && !c.getId().isBlank())
                .map(c -> new OutlineCollectionCandidateDTO(
                        c.getId(),
                        c.getName(),
                        c.getUrlId(),
                        c.getColor(),
                        c.getIcon(),
                        c.getDescription(),
                        mirrored.contains(c.getId())))
                .sorted(Comparator.comparing(
                        OutlineCollectionCandidateDTO::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
    }

    /**
     * Registers a collection for mirroring. Idempotent on the natural key: an existing row is
     * returned as-is. A new id is verified against the live {@code collections.list} (unknown →
     * {@link UnknownOutlineCollectionException}, 422), its catalog fields are captured server-side,
     * the row lands {@code ENABLED + PENDING}, and a sync of the waiting collections is asked for.
     */
    public RegistrationOutcome register(long workspaceId, String collectionId) {
        DocumentGrant grant = access.require(workspaceId);
        Optional<OutlineCollection> existing = collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                workspaceId, grant.connectionId(), collectionId);
        if (existing.isPresent()) {
            return new RegistrationOutcome(false, toDto(grant, existing.get()));
        }

        Instant requestedAt = collectionRepository.databaseNow();
        var matches = outlineApiClient.listCollections(grant, Supplier::get).stream()
                .filter(c -> collectionId.equals(c.getId()))
                .limit(2)
                .toList();
        if (matches.size() != 1) throw new UnknownOutlineCollectionException(collectionId);
        OutlineCollectionModel live = matches.getFirst();

        OutlineCollection row = new OutlineCollection();
        row.setWorkspaceId(workspaceId);
        row.setConnectionId(grant.connectionId());
        row.setCollectionId(collectionId);
        row.setName(live.getName());
        row.setUrlId(live.getUrlId());
        row.setColor(live.getColor());
        row.setIcon(live.getIcon());
        row.setDescription(truncateDescription(live.getDescription()));
        row.setState(MirrorState.ENABLED);
        row.setSyncStatus(SyncStatus.PENDING);
        // The provider read must finish outside the transaction. Admission and the insert share a lifecycle lock.
        OutlineCollection saved = Objects.requireNonNull(transactions.execute(status -> {
            if (!locks.share(grant.workspaceId(), grant.connection()))
                throw new ConnectionEndedException(grant.workspaceId());
            OutlineCollectionAccess.apply(row, row.getReaders().getProofGeneration(), requestedAt, live);
            return collectionRepository.save(row);
        }));

        syncRuns.sourceAdded(workspaceId, grant.connectionId(), IntegrationKind.OUTLINE);
        return new RegistrationOutcome(true, OutlineCollectionDTO.from(saved, 0L));
    }

    /**
     * Moves a mirrored collection to the target state ({@code ENABLED ⇄ PAUSED}). Requesting the
     * current state is an idempotent no-op. Resuming resets the sync status to {@code PENDING} and
     * clears the error — a frozen collection drifted while paused — and asks for a sync once that is
     * committed. A collection that Outline deleted has no way back
     * ({@link UnknownOutlineCollectionException}, 422).
     */
    public OutlineCollectionDTO updateState(long workspaceId, String collectionId, MirrorState targetState) {
        DocumentGrant grant = access.require(workspaceId);
        StateChange change =
                Objects.requireNonNull(transactions.execute(status -> changeState(grant, collectionId, targetState)));
        if (change.resumed()) syncRuns.sourceAdded(workspaceId, grant.connectionId(), IntegrationKind.OUTLINE);
        return change.collection();
    }

    private record StateChange(OutlineCollectionDTO collection, boolean resumed) {}

    private StateChange changeState(DocumentGrant grant, String collectionId, MirrorState targetState) {
        if (!locks.share(grant.workspaceId(), grant.connection()))
            throw new ConnectionEndedException(grant.workspaceId());
        OutlineCollection row = requireRegistered(grant, collectionId);
        if (row.getState() == MirrorState.DELETED) throw new UnknownOutlineCollectionException(collectionId);
        boolean changes = row.getState() != targetState;
        boolean resumes = changes && targetState == MirrorState.ENABLED;
        if (changes) {
            row.getReaders().identityChanged();
            row.setState(targetState);
            if (resumes) {
                row.setSyncStatus(SyncStatus.PENDING);
                row.setLastSyncError(null);
            } else {
                // A running Hephaestus turn may hold the collection's documents in its context folder.
                eventPublisher.publishEvent(new AgentContextChangedEvent(grant.workspaceId()));
            }
            row = collectionRepository.save(row);
        }
        return new StateChange(toDto(grant, row), resumes);
    }

    /**
     * Removes a collection from the mirror: deletes the registry row AND hard-deletes that
     * collection's {@code outline_document} rows. Erase is the point — the mirrored bodies leave
     * the database; nothing is tombstoned or retained.
     */
    @Transactional
    public void delete(long workspaceId, String collectionId) {
        DocumentGrant grant = access.require(workspaceId);
        Map<String, Object> target = Map.of(
                "workspaceId",
                workspaceId,
                "connectionId",
                grant.connectionId(),
                "collectionId",
                new NativeId(collectionId));
        // The registration before the documents: a mirror write that shares it cannot add a row behind the removal.
        var row = collectionRepository
                .lockForRemoval(workspaceId, grant.connectionId(), collectionId)
                .flatMap(collectionRepository::findById)
                .orElse(null);
        if (row == null) {
            if (journal.confirmIfRecorded(null, PrivacyJournalKind.COLLECTION_ERASED, target)) return;
            throw new EntityNotFoundException("Outline collection", collectionId);
        }
        long erased = documentErasure.eraseCollection(workspaceId, grant.connectionId(), collectionId);
        collectionRepository.delete(row);
        journal.record(PrivacyJournalKind.COLLECTION_ERASED, target);
        // The erasure revokes only the turns that read the documents, not the workspace's.
        String actor =
                SecurityUtils.getCurrentAccountId().map(id -> "account " + id).orElse("system");
        // An erasure recovery manifest lists this erase after its recovery point, so a rolled-back erase logs nothing.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "outline.collection_erased")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("connection.id", grant.connectionId())
                .addKeyValue("outline.collection.id", LoggingUtils.sanitizeForLog(collectionId))
                .log(
                        "outline.audit: collection erase — actor={} removed the collection from the mirror ({} mirrored"
                                + " document(s) erased)",
                        actor,
                        erased));
    }

    private List<OutlineCollection> registeredRows(DocumentGrant grant) {
        return collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(grant.workspaceId()).stream()
                .filter(row -> row.getConnectionId() == grant.connectionId())
                .toList();
    }

    private OutlineCollection requireRegistered(DocumentGrant grant, String collectionId) {
        return collectionRepository
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        grant.workspaceId(), grant.connectionId(), collectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline collection", collectionId));
    }

    private OutlineCollectionDTO toDto(DocumentGrant grant, OutlineCollection row) {
        long liveCount = documentRepository.countByWorkspaceIdAndConnectionIdAndCollectionIdAndDeletedAtIsNull(
                grant.workspaceId(), grant.connectionId(), row.getCollectionId());
        return OutlineCollectionDTO.from(row, liveCount);
    }

    private Map<String, Long> liveCountsByCollection(DocumentGrant grant) {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] rowCount : documentRepository.countLiveByCollection(grant.workspaceId(), grant.connectionId())) {
            counts.put((String) rowCount[0], (Long) rowCount[1]);
        }
        return counts;
    }

    private static @Nullable String truncateDescription(@Nullable String description) {
        if (description == null) {
            return null;
        }
        return description.length() <= MAX_DESCRIPTION_LENGTH
                ? description
                : description.substring(0, MAX_DESCRIPTION_LENGTH);
    }
}
