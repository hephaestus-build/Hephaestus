package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Observations;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.ResourceReaderRepository;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.work.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class WorkspaceSyncTargetProvider implements RepositorySyncScope, RepositoryScopeProvider {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSyncTargetProvider.class);

    private final SyncedWorkspaces workspaces;
    private final WorkspaceSyncStates states;
    private final RepositoryToMonitorRepository repositoryToMonitorRepository;
    private final ResourceReaderRepository resourceReaderRepository;
    private final Removals removals;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final ActiveConnections sources;
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;
    private final Observations observations;
    private final ConnectionLocks connectionLocks;

    private final RepositoryMonitorReplacement replacement;
    private final MeterRegistry meterRegistry;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public WorkspaceSyncTargetProvider(
            SyncedWorkspaces workspaces,
            WorkspaceSyncStates states,
            RepositoryToMonitorRepository repositoryToMonitorRepository,
            ResourceReaderRepository resourceReaderRepository,
            Removals removals,
            WorkspaceScopeFilter workspaceScopeFilter,
            ActiveConnections sources,
            RepositoryMonitorReplacement replacement,
            ApplicationEventPublisher eventPublisher,
            MeterRegistry meterRegistry,
            PrivacyJournal journal,
            Observations observations,
            ConnectionLocks connectionLocks) {
        this.connectionLocks = connectionLocks;
        this.observations = observations;
        this.meterRegistry = meterRegistry;
        this.journal = journal;
        this.workspaces = workspaces;
        this.states = states;
        this.repositoryToMonitorRepository = repositoryToMonitorRepository;
        this.resourceReaderRepository = resourceReaderRepository;
        this.removals = removals;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.eventPublisher = eventPublisher;
        this.replacement = replacement;
    }

    /** Whether the source connection lets the scope sync. {@code ConnectionProblemService} logs the change. */
    private boolean syncable(SyncedWorkspace workspace, IntegrationKind kind) {
        var pause = pauseReason(workspace.id());
        if (pause.isEmpty()) return true;
        meterRegistry
                .counter(
                        MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED,
                        "kind",
                        kind.name().toLowerCase(Locale.ROOT),
                        "reason",
                        pause.get())
                .increment();
        return false;
    }

    /** Why the source cannot sync now, because each call would only repeat the refusal. */
    private Optional<String> pauseReason(long workspaceId) {
        return sources.findActive(workspaceId).flatMap(source -> {
            if (source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) return Optional.of("provider_suspended");
            return source.has(ConnectionProblemType.CREDENTIAL_REFUSED)
                    ? Optional.of("credential_revoked")
                    : Optional.empty();
        });
    }

    private boolean hasActiveProvider(SyncedWorkspace workspace, IntegrationKind kind) {
        return source(workspace)
                .map(ActiveConnection::kind)
                .filter(kind::equals)
                .isPresent();
    }

    private Optional<ActiveConnection> source(SyncedWorkspace workspace) {
        try {
            var active = sources.findActive(workspace.id());
            active.ifPresent(source -> SyncRunFence.requireSource(workspace.id(), source.fencingToken()));
            return active;
        } catch (IllegalStateException e) {
            // Ambiguous provider configuration must exclude only its own tenant from fleet enumeration.
            log.error(
                    "Skipping workspace from sync enumeration: reason=dualActiveProvider,"
                            + " workspaceId={}, errorType={}",
                    workspace.id(),
                    e.getClass().getName());
            return Optional.empty();
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<RepositoryToMonitor> monitorsForSync(Long scopeId) {
        return workspaces
                .find(scopeId)
                // Apply repository filter to respect monitoring
                // configuration (e.g., dev environment limits)
                .map(ws -> repositoryToMonitorRepository.findByWorkspaceId(scopeId).stream()
                        .filter(allowedIn(ws))
                        .toList())
                .orElse(List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean activeForSync(Long scopeId) {
        return workspaces
                .find(scopeId)
                .map(ws -> ws.active() && pauseReason(ws.id()).isEmpty())
                .orElse(false);
    }

    @Override
    public Map<Long, List<Long>> getActiveScopesForRepositories(long providerId, Collection<Long> repositoryNativeIds) {
        Map<Long, Boolean> active = new HashMap<>();
        Map<Long, List<Long>> scopes = new HashMap<>();
        if (repositoryNativeIds.isEmpty()) return scopes;
        for (var monitor :
                repositoryToMonitorRepository.findByNativeIdsOnSourceProvider(repositoryNativeIds, providerId)) {
            Long workspaceId = monitor.getWorkspaceId();
            if (!active.computeIfAbsent(workspaceId, this::activeForSync)) continue;
            scopes.computeIfAbsent(monitor.getNativeId(), _ -> new ArrayList<>())
                    .add(workspaceId);
        }
        return scopes;
    }

    private Optional<RepositoryToMonitor> monitorForRun(Long id) {
        var monitor = repositoryToMonitorRepository.findById(id);
        monitor.ifPresent(row -> SyncRunFence.requireTarget(row.getWorkspaceId(), row.getConnectionId()));
        return monitor;
    }

    @Override
    @Transactional
    public void recordSynced(Long syncTargetId, SyncedPart syncType, Instant syncedAt) {
        monitorForRun(syncTargetId)
                .ifPresentOrElse(
                        rtm -> {
                            switch (syncType) {
                                case LABELS -> rtm.setLabelsSyncedAt(syncedAt);
                                case MILESTONES -> rtm.setMilestonesSyncedAt(syncedAt);
                                case ISSUES -> rtm.setIssuesSyncedAt(syncedAt);
                                case PULL_REQUESTS -> rtm.setPullRequestsSyncedAt(syncedAt);
                                case COLLABORATORS -> rtm.setCollaboratorsSyncedAt(syncedAt);
                                case FULL_REPOSITORY -> rtm.setRepositorySyncedAt(syncedAt);
                                default -> {}
                            }
                            repositoryToMonitorRepository.save(rtm);
                        },
                        () -> log.debug(
                                "Skipped sync timestamp update: reason=syncTargetNotFound," + " syncTargetId={}",
                                syncTargetId));
    }

    @Override
    public ReadersRead beginReadersProof(Long scopeId, Long syncTargetId, long repositoryNativeId, long providerId) {
        var batch = observations.capture(scopeId, providerId, syncTargetId);
        var read = batch.forRepository(repositoryNativeId);
        return read.syncTargetId() != null
                ? read
                : new ReadersRead(
                        scopeId,
                        syncTargetId,
                        repositoryNativeId,
                        providerId,
                        -1,
                        batch.requestedAt(),
                        batch.credential());
    }

    @Override
    public RepositoryReads beginRepositoryReads(Long scopeId, long providerId) {
        return observations.capture(scopeId, providerId, null);
    }

    @Override
    public void recordRepositoryLoss(ReadersRead read) {
        observations.recordLoss(read);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return repositoryToMonitorRepository.readersListingDue(scopeId, syncTargetId, now.minus(renewAfter));
    }

    @Override
    @Transactional
    public void recordRepositoryReaders(ReadersRead read, ReaderListing listing) {
        Long monitorId = read.syncTargetId();
        if (monitorId == null) {
            return;
        }
        // The person-data fence comes before the monitor lock, in the order erasure takes them: erasure holds the
        // fence while its removal of a collaborator locks the monitors. A person whom erasure removed is never stored.
        List<Long> admitted = listing instanceof ReaderListing.Listed listed
                ? admitted(read.providerId(), listed.readerNativeIds())
                : List.of();
        String outcome = switch (listing) {
            case ReaderListing.Listed _ -> "LISTED";
            case ReaderListing.Stopped stopped -> stopped.reason().name();
            case ReaderListing.NotListable _ -> ProofReason.READERS_NOT_LISTABLE.name();
        };
        var credential = read.credential();
        if (credential == null) return;
        if (listing instanceof ReaderListing.Listed
                && connectionLocks
                        .lockRepositoryAnswer(
                                read.scopeId(),
                                read.providerId(),
                                credential.connectionId(),
                                credential.generation(),
                                credential.lifecycleGeneration())
                        .filter(answer -> answer.access().permitsListing(credential.accessGeneration()))
                        .isEmpty()) return;
        boolean applied =
                resourceReaderRepository.storeReaders(read.scopeId(), read, outcome, admitted.toArray(Long[]::new));
        if (!applied) {
            log.debug(
                    "Skipped reader listing: reason=answerOverlappedOrCredentialChanged, scopeId={}, syncTargetId={},"
                            + " outcome={}",
                    read.scopeId(),
                    monitorId,
                    outcome);
        }
    }

    /**
     * The readers that the person-data fence admits, holding the fence until this transaction ends. Sorted, so two
     * listings take the fence's locks in one order.
     */
    private List<Long> admitted(long providerId, Set<Long> readerNativeIds) {
        List<Long> sorted = readerNativeIds.stream().sorted().toList();
        if (sorted.isEmpty()
                || removals.holdForWrite(sorted.stream()
                        .map(reader -> identity(providerId, reader))
                        .toList())) {
            return sorted;
        }
        return sorted.stream()
                .filter(reader -> removals.holdForWrite(List.of(identity(providerId, reader))))
                .toList();
    }

    private static PersonIdentity identity(long providerId, long readerNativeId) {
        return new PersonIdentity(providerId, Long.toString(readerNativeId), null);
    }

    @Override
    @Transactional
    public void recordReaderRemoved(long providerId, long readerNativeId, Collection<Long> repositoryNativeIds) {
        if (!repositoryNativeIds.isEmpty()) {
            resourceReaderRepository.forgetReader(providerId, repositoryNativeIds.toArray(Long[]::new), readerNativeId);
        }
    }

    @Override
    @Transactional
    public void recordRepositoryReadersStale(long providerId, long repositoryNativeId) {
        resourceReaderRepository.endListings(providerId, repositoryNativeId);
    }

    /**
     * The monitored repository, row-locked for this transaction and read again from the database, so its proof is the
     * one that other replicas committed, also when this transaction already holds the entity. With a workspace, a
     * monitor of another workspace is neither locked nor returned.
     */
    private Optional<RepositoryToMonitor> locked(Long syncTargetId, @Nullable Long workspaceId) {
        EntityManager entities = Objects.requireNonNull(entityManager);
        entities.flush();
        List<RepositoryToMonitor> found = entities.createQuery(
                        "SELECT m FROM RepositoryToMonitor m WHERE m.id = :id"
                                + " AND (:workspaceId IS NULL OR m.workspaceId = :workspaceId)",
                        RepositoryToMonitor.class)
                .setParameter("id", syncTargetId)
                .setParameter("workspaceId", workspaceId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RepositoryToMonitor rtm = found.getFirst();
        entities.refresh(rtm);
        return Optional.of(rtm);
    }

    @Override
    public void recordSyncError(Long syncTargetId, ErrorPass pass, @Nullable String error) {
        switch (pass) {
            case RECENT ->
                monitorForRun(syncTargetId)
                        .ifPresent(row -> repositoryToMonitorRepository.updateRecentSyncError(row.getId(), error));
            case HISTORICAL_BACKFILL ->
                repositoryToMonitorRepository.updateHistoricalBackfillSyncError(syncTargetId, error);
        }
    }

    @Override
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        if (!isRepositoryUnavailable(scopeId, syncTargetId)
                || monitorForRun(syncTargetId).isEmpty()) {
            return false;
        }
        Instant now = Instant.now();
        return repositoryToMonitorRepository.reserveUnavailableRecheck(
                        scopeId, syncTargetId, now, now.plus(Duration.ofDays(1)))
                == 0;
    }

    @Override
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return repositoryToMonitorRepository.existsByWorkspaceIdAndIdAndUnavailableSinceIsNotNull(
                scopeId, syncTargetId);
    }

    @Override
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        if (monitorForRun(syncTargetId).isPresent())
            repositoryToMonitorRepository.retryUnavailable(scopeId, syncTargetId);
    }

    @Override
    public void recheckUnavailableRepositories(Long scopeId) {
        sources.findActive(scopeId).ifPresent(source -> {
            SyncRunFence.requireSource(scopeId, source.fencingToken());
            repositoryToMonitorRepository.recheckUnavailable(scopeId, source.connectionId());
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> workspace(Long scopeId) {
        return workspaces.find(scopeId);
    }

    @Override
    public WorkspaceSyncStates.Times scopeTimes(Long scopeId, ConnectionFencingToken source) {
        return states.times(scopeId, source);
    }

    @Override
    @Transactional
    public void recordScopeSynced(Long scopeId, ConnectionFencingToken source, SyncedPart syncType, Instant syncedAt) {
        switch (syncType) {
            case ISSUE_TYPES -> states.recordSynced(scopeId, source, WorkspaceSyncStates.Part.ISSUE_TYPES, syncedAt);
            case ISSUE_DEPENDENCIES ->
                states.recordSynced(scopeId, source, WorkspaceSyncStates.Part.ISSUE_DEPENDENCIES, syncedAt);
            case SUB_ISSUES -> states.recordSynced(scopeId, source, WorkspaceSyncStates.Part.SUB_ISSUES, syncedAt);
            default -> {}
        }
    }

    @Override
    @Transactional
    public void recordTeamsSynced(Long scopeId, ConnectionFencingToken source, Instant syncedAt) {
        states.recordSynced(scopeId, source, WorkspaceSyncStates.Part.TEAMS, syncedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RepositoryToMonitor> monitor(Long syncTargetId) {
        return repositoryToMonitorRepository.findById(syncTargetId);
    }

    @Override
    @Transactional
    public boolean restartCompletedBackfill(
            long workspaceId,
            Long syncTargetId,
            int providerCount,
            long storedCount,
            boolean repairIncompleteCoverage) {
        return repositoryToMonitorRepository.restartCompletedBackfill(
                        workspaceId, syncTargetId, providerCount, storedCount, repairIncompleteCoverage)
                != 0;
    }

    @Override
    @Transactional
    public void recordBackfillState(
            Long syncTargetId,
            MonitoredWork work,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        switch (work) {
            case ISSUE -> updateIssueBackfillState(syncTargetId, highWaterMark, checkpoint, lastRunAt);
            case PULL_REQUEST -> updatePullRequestBackfillState(syncTargetId, highWaterMark, checkpoint, lastRunAt);
        }
    }

    private void updateIssueBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        repositoryToMonitorRepository
                .findById(syncTargetId)
                .ifPresentOrElse(
                        rtm -> {
                            if (highWaterMark != null) {
                                rtm.setIssueBackfillHighWaterMark(highWaterMark);
                            }
                            if (checkpoint != null) {
                                rtm.setIssueBackfillCheckpoint(checkpoint);
                            }
                            if (lastRunAt != null) {
                                rtm.setBackfillLastRunAt(lastRunAt);
                            }
                            repositoryToMonitorRepository.save(rtm);
                        },
                        () ->
                                // DEBUG: Expected during workspace reconfiguration when repository
                                // is removed mid-sync
                                log.debug(
                                        "Skipped issue backfill state update:"
                                                + " reason=syncTargetNotFound, syncTargetId={}",
                                        syncTargetId));
    }

    private void updatePullRequestBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        repositoryToMonitorRepository
                .findById(syncTargetId)
                .ifPresentOrElse(
                        rtm -> {
                            if (highWaterMark != null) {
                                rtm.setPullRequestBackfillHighWaterMark(highWaterMark);
                            }
                            if (checkpoint != null) {
                                rtm.setPullRequestBackfillCheckpoint(checkpoint);
                            }
                            if (lastRunAt != null) {
                                rtm.setBackfillLastRunAt(lastRunAt);
                            }
                            repositoryToMonitorRepository.save(rtm);
                        },
                        () ->
                                // DEBUG: Expected during workspace reconfiguration when repository
                                // is removed mid-sync
                                log.debug(
                                        "Skipped pull request backfill state update:"
                                                + " reason=syncTargetNotFound, syncTargetId={}",
                                        syncTargetId));
    }

    @Override
    @Transactional
    public void removeMonitor(Long syncTargetId) {
        removeMonitor(syncTargetId, true);
    }

    private void removeMonitor(Long syncTargetId, boolean releasingScope) {
        repositoryToMonitorRepository.findById(syncTargetId).ifPresent(monitor -> {
            Long workspaceId = monitor.getWorkspaceId();
            List<Long> repositoryIds = repositoryToMonitorRepository.findSourceRepositoryIdsForRemoval(syncTargetId);
            repositoryToMonitorRepository.delete(monitor);
            repositoryToMonitorRepository.flush();
            if (releasingScope) {
                journal.record(
                        PrivacyJournalKind.REPOSITORY_REMOVED,
                        Map.of("workspaceId", workspaceId, "monitorId", syncTargetId));
            }
            eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, repositoryIds));
        });
    }

    @Override
    @Transactional
    public boolean mergeMonitors(Long keptSyncTargetId, Long duplicateSyncTargetId) {
        RepositoryToMonitor kept =
                repositoryToMonitorRepository.findById(keptSyncTargetId).orElse(null);
        RepositoryToMonitor duplicate =
                repositoryToMonitorRepository.findById(duplicateSyncTargetId).orElse(null);
        if (kept == null || duplicate == null) {
            return false;
        }
        Long workspaceId = kept.getWorkspaceId();
        if (!workspaceId.equals(duplicate.getWorkspaceId()) || kept.getConnectionId() != duplicate.getConnectionId()) {
            return false;
        }
        // An empty list is a policy too; neither monitor's generated paths may be discarded.
        if (!kept.getGeneratedPaths().equals(duplicate.getGeneratedPaths())) {
            log.warn(
                    "Skipped repository monitor merge: reason=generatedPathsDiffer, workspaceId={}, syncTargetId={},"
                            + " keptSyncTargetId={}",
                    workspaceId,
                    duplicateSyncTargetId,
                    keptSyncTargetId);
            return false;
        }
        replacement.beforeReplacement(workspaceId, duplicateSyncTargetId, keptSyncTargetId);
        removeMonitor(duplicateSyncTargetId, false);
        return true;
    }

    @Override
    @Transactional
    public void reconcileMonitorIdentity(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        reconcileSyncTargetInTransaction(syncTargetId, resolvedNativeId, resolvedNameWithOwner);
    }

    private void reconcileSyncTargetInTransaction(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        if (syncTargetId == null) {
            return;
        }
        locked(syncTargetId, null).ifPresent(rtm -> {
            Long workspaceId = rtm.getWorkspaceId();
            if (!rtm.getNativeId().equals(resolvedNativeId)) return;
            boolean nameChanged = false;
            boolean nameDiffers = resolvedNameWithOwner != null
                    && !resolvedNameWithOwner.isBlank()
                    && !resolvedNameWithOwner.equals(rtm.getNameWithOwner());
            if (nameDiffers
                    && repositoryToMonitorRepository
                            .existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCaseAndIdNot(
                                    workspaceId,
                                    rtm.getConnectionId(),
                                    Objects.requireNonNull(resolvedNameWithOwner),
                                    syncTargetId)) {
                log.warn(
                        "Skipped repository monitor re-key: reason=nameHeldByAnotherMonitor, workspaceId={},"
                                + " syncTargetId={}, nativeId={}",
                        workspaceId,
                        syncTargetId,
                        rtm.getNativeId());
            } else if (nameDiffers) {
                log.info(
                        "Re-keying repository monitor after upstream"
                                + " rename/transfer: syncTargetId={}, oldName={},"
                                + " newName={}, nativeId={}",
                        syncTargetId,
                        sanitizeForLog(rtm.getNameWithOwner()),
                        sanitizeForLog(resolvedNameWithOwner),
                        rtm.getNativeId());
                rtm.setNameWithOwner(Objects.requireNonNull(resolvedNameWithOwner));
                nameChanged = true;
            }

            if (nameChanged) {
                repositoryToMonitorRepository.saveAndFlush(rtm);
            }
            List<Long> repositoryIds = repositoryToMonitorRepository.findSourceRepositoryIdsOfMonitor(syncTargetId);
            eventPublisher.publishEvent(new MonitoredRepositoriesConfirmedEvent(workspaceId, repositoryIds));
        });
    }

    @Override
    @Transactional
    public void reconcileMonitorsOfRepository(
            long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        if (nativeId == null || newNameWithOwner == null || newNameWithOwner.isBlank()) {
            return;
        }
        // Shared repositories mean N monitors for one nativeId on this provider — re-key each,
        // reusing the single
        // re-key/consumer-refresh body so webhook healing and reconcile healing cannot diverge.
        for (RepositoryToMonitor rtm :
                repositoryToMonitorRepository.findByNativeIdsOnSourceProvider(List.of(nativeId), providerId)) {
            reconcileSyncTargetInTransaction(rtm.getId(), nativeId, newNameWithOwner);
        }
    }

    @Override
    @Transactional
    public void recordRecentWindow(
            Long syncTargetId, MonitoredWork kind, @Nullable String cursor, @Nullable Instant startedAt) {
        monitorForRun(syncTargetId).ifPresent(rtm -> {
            switch (kind) {
                case ISSUE -> {
                    rtm.setIssueRecentCursor(cursor);
                    rtm.setIssueRecentWindowStart(startedAt);
                }
                case PULL_REQUEST -> {
                    rtm.setPullRequestRecentCursor(cursor);
                    rtm.setPullRequestRecentWindowStart(startedAt);
                }
            }
            repositoryToMonitorRepository.save(rtm);
        });
    }

    @Override
    @Transactional
    public void recordSyncCursor(Long syncTargetId, MonitoredWork kind, @Nullable String cursor) {
        monitorForRun(syncTargetId)
                .ifPresentOrElse(
                        rtm -> {
                            switch (kind) {
                                case ISSUE -> rtm.setIssueSyncCursor(cursor);
                                case PULL_REQUEST -> rtm.setPullRequestSyncCursor(cursor);
                            }
                            repositoryToMonitorRepository.save(rtm);
                        },
                        () ->
                                // DEBUG: Expected during workspace reconfiguration when repository
                                // is removed mid-sync
                                log.debug(
                                        "Skipped sync cursor update: reason=syncTargetNotFound,"
                                                + " kind={}, syncTargetId={}",
                                        kind,
                                        syncTargetId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncedWorkspace> syncScopes(IntegrationKind kind) {
        List<SyncedWorkspace> allWorkspaces = workspaces.teams();

        return allWorkspaces.stream()
                .filter(SyncedWorkspace::active)
                .filter(ws -> hasActiveProvider(ws, kind))
                .filter(ws -> workspaceScopeFilter.isWorkspaceAllowed(ws.accountLogin()))
                .filter(ws -> syncable(ws, kind))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> syncScope(Long scopeId, IntegrationKind kind) {
        return workspaces
                .find(scopeId)
                .filter(SyncedWorkspace::active)
                .filter(ws -> hasActiveProvider(ws, kind))
                .filter(ws -> workspaceScopeFilter.isWorkspaceAllowed(ws.accountLogin()))
                .filter(ws -> syncable(ws, kind));
    }

    private Predicate<RepositoryToMonitor> allowedIn(SyncedWorkspace workspace) {
        ActiveConnection source = source(workspace).orElse(null);
        return monitor -> source != null
                && monitor.getConnectionId() == source.connectionId()
                && workspaceScopeFilter.mayMonitor(workspace.accountLogin(), source.kind(), monitor);
    }

    @Override
    public List<RepositoryToMonitor> allowedMonitors(SyncedWorkspace workspace) {
        // Filter repositories by workspace scope
        return repositoryToMonitorRepository.findByWorkspaceId(workspace.id()).stream()
                .filter(allowedIn(workspace))
                .toList();
    }
}
