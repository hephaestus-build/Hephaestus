package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.integrations.outline.MirrorRead;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

/**
 * Admin control plane for the mirrored-collection registry. Owns every repository touch for the
 * collection admin surface (the controller stays thin per the {@code controllersDoNotAccessRepositories}
 * arch rule) and resolves the ACTIVE Outline connection up front so every operation 404s
 * cleanly when it ended or belongs to another workspace.
 *
 * <p>Deliberately not transactional around live Outline calls so no pooled connection is held across
 * the wire.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineCollectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(OutlineCollectionAdminService.class);

    /** Matches {@code outline_collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final Outline access;
    private final ConnectionLocks locks;
    private final TransactionOperations transactions;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineDocumentRepository documentRepository;
    private final OutlineDocumentErasure documentErasure;
    private final OutlineContent content;
    private final SyncRuns syncRuns;
    private final ApplicationEventPublisher eventPublisher;

    private final PrivacyJournal journal;

    private Access require(long workspaceId, long connectionId) {
        return access.access(workspaceId, connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(connectionId)));
    }

    /** For an address that names no connection. It must not choose one of several. */
    public long onlyConnection(long workspaceId) {
        var active = access.active(workspaceId);
        if (active.isEmpty()) throw new EntityNotFoundException("Outline connection", Long.toString(workspaceId));
        if (active.size() > 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This workspace has several Outline connections. Choose one of them.");
        return active.getFirst().connectionId();
    }

    /** Whether a registration created the row (201) or hit an existing one (idempotent 200). */
    public record RegistrationOutcome(boolean created, OutlineCollectionDTO collection) {}

    /** The registered collections of the workspace's install, ordered by registration time. */
    public List<OutlineCollectionDTO> listCollections(long workspaceId, long connectionId) {
        Access grant = require(workspaceId, connectionId);
        Map<String, Long> liveCounts = liveCountsByCollection(grant);
        return registeredRows(grant).stream()
                .map(row -> OutlineCollectionDTO.from(row, liveCounts.getOrDefault(row.getCollectionId(), 0L)))
                .toList();
    }

    /**
     * Live proxy to {@code collections.list}: every collection the token can see, flagged with whether it is
     * already mirrored. Doubles as the connectivity probe — unreachable surfaces as 502, throttled as 503.
     */
    public List<OutlineCollectionCandidateDTO> listCandidates(long workspaceId, long connectionId) {
        Access grant = require(workspaceId, connectionId);
        Set<String> mirrored = registeredRows(grant).stream()
                .map(OutlineCollection::getCollectionId)
                .collect(Collectors.toSet());
        return MirrorRead.catalog(content.catalog(grant, OutlineContent.Person.PICKER)).stream()
                .filter(c -> c.id() != null && !c.id().isBlank())
                .map(c -> new OutlineCollectionCandidateDTO(
                        c.id(), c.name(), c.urlId(), c.color(), c.icon(), c.description(), mirrored.contains(c.id())))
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
    public RegistrationOutcome register(long workspaceId, long connectionId, String collectionId) {
        Access grant = require(workspaceId, connectionId);
        Optional<OutlineCollection> existing = collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                workspaceId, grant.connectionId(), collectionId);
        if (existing.isPresent()) {
            return new RegistrationOutcome(false, toDto(grant, existing.get()));
        }

        Entry live = MirrorRead.catalog(content.catalog(grant, OutlineContent.Person.REGISTRATION)).stream()
                .filter(c -> collectionId.equals(c.id()))
                .findFirst()
                .orElseThrow(() -> new UnknownOutlineCollectionException(collectionId));

        OutlineCollection row = new OutlineCollection();
        row.setWorkspaceId(workspaceId);
        row.setConnectionId(grant.connectionId());
        row.setCollectionId(collectionId);
        row.setName(live.name());
        row.setUrlId(live.urlId());
        row.setColor(live.color());
        row.setIcon(live.icon());
        row.setDescription(truncateDescription(live.description()));
        row.setState(MirrorState.ENABLED);
        row.setSyncStatus(SyncStatus.PENDING);
        // The provider read must finish outside the transaction. Admission and the insert share a lifecycle lock.
        OutlineCollection saved = Objects.requireNonNull(transactions.execute(status -> {
            if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant())))
                throw new ConnectionEndedException(grant.workspaceId());
            return collectionRepository.save(row);
        }));

        requestRead(grant);
        return new RegistrationOutcome(true, OutlineCollectionDTO.from(saved, 0L));
    }

    /**
     * Moves a mirrored collection to the target state ({@code ENABLED ⇄ PAUSED}). Requesting the
     * current state is an idempotent no-op. Resuming resets the sync status to {@code PENDING} and
     * clears the error — a frozen collection drifted while paused — and asks for a sync once that is
     * committed. A collection that Outline deleted has no way back
     * ({@link UnknownOutlineCollectionException}, 422).
     */
    public OutlineCollectionDTO updateState(
            long workspaceId, long connectionId, String collectionId, MirrorState targetState) {
        Access grant = require(workspaceId, connectionId);
        StateChange change =
                Objects.requireNonNull(transactions.execute(status -> changeState(grant, collectionId, targetState)));
        if (change.resumed()) requestRead(grant);
        return change.collection();
    }

    private void requestRead(Access grant) {
        syncRuns.sourceAdded(new WorkspaceConnectionRef(
                IntegrationKind.OUTLINE, grant.workspaceId(), grant.teamId(), grant.connectionId()));
    }

    private record StateChange(OutlineCollectionDTO collection, boolean resumed) {}

    private StateChange changeState(Access grant, String collectionId, MirrorState targetState) {
        OutlineCollection row = requireRegistered(grant, collectionId);
        if (row.getState() == MirrorState.DELETED) throw new UnknownOutlineCollectionException(collectionId);
        boolean changes = row.getState() != targetState;
        boolean resumes = changes && targetState == MirrorState.ENABLED;
        if (changes) {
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
    public void delete(long workspaceId, long connectionId, String collectionId) {
        Access grant = require(workspaceId, connectionId);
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

    private List<OutlineCollection> registeredRows(Access grant) {
        return collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(grant.workspaceId()).stream()
                .filter(row -> row.getConnectionId() == grant.connectionId())
                .toList();
    }

    private OutlineCollection requireRegistered(Access grant, String collectionId) {
        // A disconnect takes the registration before it invalidates a running conversation. Pause in that order too.
        return collectionRepository
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        grant.workspaceId(), grant.connectionId(), collectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline collection", collectionId));
    }

    private OutlineCollectionDTO toDto(Access grant, OutlineCollection row) {
        long liveCount = documentRepository.countByWorkspaceIdAndConnectionIdAndCollectionIdAndDeletedAtIsNull(
                grant.workspaceId(), grant.connectionId(), row.getCollectionId());
        return OutlineCollectionDTO.from(row, liveCount);
    }

    private Map<String, Long> liveCountsByCollection(Access grant) {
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
