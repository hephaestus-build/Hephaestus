package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Entry;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.MirrorRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.AvailableCollectionsDTO.AvailableCollectionDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    /** Matches {@code outline.collection.description}'s column width. */
    private static final int MAX_DESCRIPTION_LENGTH = 2048;

    private final Outline access;
    private final ConnectionLocks locks;
    private final TransactionOperations transactions;
    private final OutlineCollectionRepository collectionRepository;
    private final OutlineDocumentErasure documentErasure;
    private final OutlineContent content;
    private final SyncRuns syncRuns;
    private final ApplicationEventPublisher eventPublisher;

    private final PrivacyJournal journal;
    private final OutlineMembershipRepository memberships;

    private Access require(long workspaceId, long connectionId) {
        return access.access(workspaceId, connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(connectionId)));
    }

    /** What the token can see in Outline now and the connection does not include, by name. */
    public List<AvailableCollectionDTO> listAvailable(long workspaceId, long connectionId) {
        Access grant = require(workspaceId, connectionId);
        Set<String> included = collectionRepository.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .map(OutlineCollection::getCollectionId)
                .collect(Collectors.toSet());
        var available = new ArrayList<AvailableCollectionDTO>();
        for (Entry entry : MirrorRead.catalog(content.catalog(grant, OutlineContent.Person.PICKER))) {
            String id = entry.id();
            if (id == null || id.isBlank() || included.contains(id)) continue;
            available.add(new AvailableCollectionDTO(id, Objects.requireNonNullElse(entry.name(), id)));
        }
        available.sort(Comparator.comparing(AvailableCollectionDTO::name, String.CASE_INSENSITIVE_ORDER));
        return available;
    }

    /**
     * Registers collections for mirroring and leaves those that are registered as they are. One read of the live
     * {@code collections.list} verifies the new ones. Their catalog fields are captured server-side, the rows land
     * {@code ENABLED + PENDING} together, and a sync of the waiting collections is asked for.
     * An id that Outline does not show to the connection gets no row.
     */
    public void register(long workspaceId, long connectionId, Collection<String> collectionIds) {
        Access grant = require(workspaceId, connectionId);
        var wanted = new LinkedHashSet<>(collectionIds);
        wanted.removeIf(id -> collectionRepository
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connectionId, id)
                .isPresent());
        if (wanted.isEmpty()) return;

        var rows = new ArrayList<OutlineCollection>();
        for (Entry entry : MirrorRead.catalog(content.catalog(grant, OutlineContent.Person.REGISTRATION))) {
            String id = entry.id();
            if (id != null && wanted.remove(id)) rows.add(newRow(grant, id, entry));
        }
        if (rows.isEmpty()) return;
        // The provider read must finish outside the transaction. Admission and the insert share a lifecycle lock.
        transactions.executeWithoutResult(status -> {
            if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant())))
                throw new ConnectionEndedException(grant.workspaceId());
            collectionRepository.saveAll(rows);
        });
        requestRead(grant);
    }

    private static OutlineCollection newRow(Access grant, String collectionId, Entry live) {
        OutlineCollection row = new OutlineCollection();
        row.setWorkspaceId(grant.workspaceId());
        row.setConnectionId(grant.connectionId());
        row.setCollectionId(collectionId);
        row.setName(live.name());
        row.setUrlId(live.urlId());
        row.setColor(live.color());
        row.setIcon(live.icon());
        row.setDescription(truncateDescription(live.description()));
        row.setState(MirrorState.ENABLED);
        row.setSyncStatus(SyncStatus.PENDING);
        return row;
    }

    /**
     * Moves a mirrored collection to the target state ({@code ENABLED ⇄ PAUSED}). Requesting the
     * current state is an idempotent no-op. Resuming resets the sync status to {@code PENDING} and
     * clears the error — a frozen collection drifted while paused — and asks for a sync once that is
     * committed. A collection that Outline deleted has no way back
     * ({@link UnknownOutlineCollectionException}, 422).
     */
    public void updateState(long workspaceId, long connectionId, String collectionId, MirrorState targetState) {
        Access grant = require(workspaceId, connectionId);
        boolean resumed =
                Objects.requireNonNull(transactions.execute(status -> changeState(grant, collectionId, targetState)));
        if (resumed) requestRead(grant);
    }

    private void requestRead(Access grant) {
        syncRuns.sourceAdded(new WorkspaceConnectionRef(
                IntegrationKind.OUTLINE, grant.workspaceId(), grant.teamId(), grant.connectionId()));
    }

    /** @return whether the collection resumes, so that it needs a read */
    private boolean changeState(Access grant, String collectionId, MirrorState targetState) {
        OutlineCollection row = requireRegistered(grant, collectionId);
        if (row.getState() == MirrorState.DELETED) throw new UnknownOutlineCollectionException(collectionId);
        boolean changes = row.getState() != targetState;
        boolean resumes = changes && targetState == MirrorState.ENABLED;
        if (changes) {
            if (!resumes) memberships.delete(row);
            row.setState(targetState);
            if (resumes) {
                row.setSyncStatus(SyncStatus.PENDING);
                row.setLastSyncError(null);
            } else {
                // A running Hephaestus turn may hold the collection's documents in its context folder.
                eventPublisher.publishEvent(new AgentContextChangedEvent(grant.workspaceId()));
            }
            collectionRepository.save(row);
        }
        return resumes;
    }

    /**
     * Removes a collection from the mirror: deletes the registry row AND hard-deletes that
     * collection's {@code outline.document} rows. Erase is the point — the mirrored bodies leave
     * the database; nothing is tombstoned or retained.
     *
     * @param version the id of the registration that the admin saw. One that was made since is not removed
     */
    @Transactional
    public void delete(long workspaceId, long connectionId, String collectionId, String version) {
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
                .flatMap(id -> collectionRepository.findByWorkspaceIdAndId(workspaceId, id))
                .orElse(null);
        if (row == null) {
            if (journal.confirmIfRecorded(null, PrivacyJournalKind.COLLECTION_ERASED, target)) return;
            throw new EntityNotFoundException("Outline collection", collectionId);
        }
        if (!Long.toString(row.getId()).equals(version)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This collection was ended and included again after the list was loaded. Reload and try again.");
        }
        memberships.delete(row);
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

    private OutlineCollection requireRegistered(Access grant, String collectionId) {
        // A disconnect takes the registration before it invalidates a running conversation. Pause in that order too.
        return collectionRepository
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        grant.workspaceId(), grant.connectionId(), collectionId)
                .orElseThrow(() -> new EntityNotFoundException("Outline collection", collectionId));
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
