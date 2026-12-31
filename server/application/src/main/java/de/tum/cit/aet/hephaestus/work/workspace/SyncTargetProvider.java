package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.work.contract.RepositoryMonitorReplacement;
import de.tum.cit.aet.hephaestus.work.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.Observations;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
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
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The repositories that each workspace syncs, and what the sync stores about them: when each part was read, how far a
 * backfill got, which repository is missing upstream and who can read it. A sync target is one monitored repository.
 *
 * <p>A write checks first that the running sync still holds its job and its connection ({@link SyncRunWriteCheck}). A
 * public write without this check says why.
 */
@Component
public class SyncTargetProvider implements RecentRepositoryReads, RepositoryScopeProvider {

    private static final Logger log = LoggerFactory.getLogger(SyncTargetProvider.class);
    private static final int MINIMUM_GAP = 20;

    private final SyncedWorkspaces workspaces;
    private final WorkspaceSyncStates states;
    private final RepositoryToMonitorRepository repositoryToMonitorRepository;
    private final ResourceReaderRepository resourceReaderRepository;
    private final Removals removals;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;
    private final SyncRunWriteCheck writeCheck;
    private final RepositoryMonitorEvents monitorEvents;
    private final Observations observations;
    private final RepositorySourceLocks connectionLocks;

    private final RepositoryMonitorReplacement replacement;
    private final MeterRegistry meterRegistry;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public SyncTargetProvider(
            SyncedWorkspaces workspaces,
            WorkspaceSyncStates states,
            RepositoryToMonitorRepository repositoryToMonitorRepository,
            ResourceReaderRepository resourceReaderRepository,
            Removals removals,
            WorkspaceScopeFilter workspaceScopeFilter,
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            SyncRunWriteCheck writeCheck,
            RepositoryMonitorReplacement replacement,
            RepositoryMonitorEvents monitorEvents,
            MeterRegistry meterRegistry,
            Observations observations,
            RepositorySourceLocks connectionLocks) {
        this.connectionLocks = connectionLocks;
        this.observations = observations;
        this.meterRegistry = meterRegistry;
        this.workspaces = workspaces;
        this.states = states;
        this.repositoryToMonitorRepository = repositoryToMonitorRepository;
        this.resourceReaderRepository = resourceReaderRepository;
        this.removals = removals;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.writeCheck = writeCheck;
        this.monitorEvents = monitorEvents;
        this.replacement = replacement;
    }

    /** The connection of the running job, or the only active connection of this kind outside a job. */
    private Optional<ActiveConnection> source(long workspaceId, IntegrationKind kind) {
        var run = SyncRunFence.current();
        if (run.isEmpty()) return sources.findActive(workspaceId, kind);
        var held = run.orElseThrow();
        if (held.workspaceId() != workspaceId || !held.kind().equals(kind)) return Optional.empty();
        return exactSource(workspaceId, held.connectionId(), kind);
    }

    private Optional<ActiveConnection> exactSource(long workspaceId, long connectionId, IntegrationKind kind) {
        SyncRunFence.requireTarget(workspaceId, connectionId);
        var active = sources.findActive(workspaceId, connectionId)
                .filter(source -> source.kind().equals(kind));
        active.ifPresent(source -> SyncRunFence.requireSource(workspaceId, source.fencingToken()));
        return active;
    }

    private static Optional<String> pauseReason(ActiveConnection source) {
        if (source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) return Optional.of("provider_suspended");
        return source.has(ConnectionProblemType.CREDENTIAL_REFUSED)
                ? Optional.of("credential_revoked")
                : Optional.empty();
    }

    private boolean syncable(ActiveConnection source) {
        var pause = pauseReason(source);
        if (pause.isEmpty()) return true;
        meterRegistry
                .counter(
                        MonitoredRepositoryMetrics.WORKSPACE_SYNC_PAUSED,
                        "kind",
                        source.kind().name().toLowerCase(Locale.ROOT),
                        "reason",
                        pause.orElseThrow())
                .increment();
        return false;
    }

    /**
     * Whether the workspace is active and its connection can sync: the provider neither suspended it nor refused its
     * credential.
     */
    @Transactional(readOnly = true)
    public boolean isScopeActiveForSync(Long workspaceId, IntegrationKind kind) {
        return workspaces
                .find(workspaceId)
                .filter(SyncedWorkspace::active)
                .flatMap(ws -> source(workspaceId, kind))
                .filter(active -> pauseReason(active).isEmpty())
                .isPresent();
    }

    @Override
    public Map<Long, List<Scope>> getActiveScopesForRepositories(
            long providerId, Collection<Long> repositoryNativeIds) {
        Map<Long, Boolean> active = new HashMap<>();
        Map<Long, List<Scope>> scopes = new HashMap<>();
        if (repositoryNativeIds.isEmpty()) return scopes;
        for (var monitor :
                repositoryToMonitorRepository.findByNativeIdsOnSourceProvider(repositoryNativeIds, providerId)) {
            long workspaceId = monitor.getWorkspaceId();
            if (!active.computeIfAbsent(
                    monitor.getConnectionId(),
                    id -> sources.findForRequests(workspaceId, id)
                            .filter(source -> pauseReason(source).isEmpty())
                            .isPresent())) continue;
            scopes.computeIfAbsent(monitor.getNativeId(), _ -> new ArrayList<>())
                    .add(new Scope(workspaceId, monitor.getConnectionId()));
        }
        return scopes;
    }

    private Optional<RepositoryToMonitor> monitorForRun(Long id) {
        var monitor = repositoryToMonitorRepository.findById(id);
        monitor.ifPresent(row -> SyncRunFence.requireTarget(row.getWorkspaceId(), row.getConnectionId()));
        return monitor;
    }

    @Transactional
    public void updateSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        writeCheck.checkWithConnection();
        storeSyncTimestamp(syncTargetId, syncType, syncedAt);
    }

    private void storeSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        updateMonitor(syncTargetId, "sync timestamp", rtm -> {
            switch (syncType) {
                case LABELS -> rtm.setLabelsSyncedAt(syncedAt);
                case MILESTONES -> rtm.setMilestonesSyncedAt(syncedAt);
                case ISSUES -> rtm.setIssuesSyncedAt(syncedAt);
                case PULL_REQUESTS -> rtm.setPullRequestsSyncedAt(syncedAt);
                case COLLABORATORS -> rtm.setCollaboratorsSyncedAt(syncedAt);
                case FULL_REPOSITORY -> rtm.setRepositorySyncedAt(syncedAt);
            }
        });
    }

    /** Takes the generation of the monitor and the database time before the provider is asked. */
    public ReadersRead beginReadersProof(Long scopeId, Long syncTargetId, long repositoryNativeId, long providerId) {
        var monitor = monitorForRun(syncTargetId)
                .filter(row -> row.getWorkspaceId().equals(scopeId)
                        && row.getProviderId() == providerId
                        && row.getNativeId() == repositoryNativeId)
                .orElse(null);
        if (monitor == null)
            return new ReadersRead(scopeId, syncTargetId, repositoryNativeId, providerId, -1, Instant.EPOCH);
        var batch = observations.capture(scopeId, providerId, monitor.getConnectionId(), syncTargetId);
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

    public RepositoryReads beginRepositoryReads(Long scopeId, long providerId, long connectionId) {
        SyncRunFence.requireTarget(scopeId, connectionId);
        return observations.capture(scopeId, providerId, connectionId, null);
    }

    @Transactional
    public void recordRepositoryLoss(ReadersRead read) {
        writeCheck.checkWithConnection();
        var credential = read.credential();
        if (credential != null) SyncRunFence.requireTarget(read.scopeId(), credential.connectionId());
        observations.recordLoss(read);
    }

    /**
     * Whether the readers of this monitor need a listing now: no listing proves them, or its proof is older than
     * {@code renewAfter}.
     */
    @Transactional(readOnly = true)
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return repositoryToMonitorRepository.readersListingDue(scopeId, syncTargetId, now.minus(renewAfter));
    }

    /**
     * Records what a listing that began as {@code read} answered. A complete listing replaces the readers and proves
     * them only if no other answer applied since the read began and the read's access is still the current one. A
     * stopped or impossible listing always applies to a monitor that still names the repository.
     */
    @Transactional
    public void recordRepositoryReaders(ReadersRead read, ReaderListing listing) {
        writeCheck.checkWithConnection();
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
        SyncRunFence.requireTarget(read.scopeId(), credential.connectionId());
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

    /**
     * The provider removed the person from these repositories: as a collaborator, from a team or from the organization.
     * Every monitor of them drops the person and moves its generation on, also if it holds no row for the person, so a
     * listing that began before the removal cannot name the person again.
     *
     * <p>No write check: a webhook reports this outside a sync, and the answer only takes access away.
     */
    @Transactional
    public void recordReaderRemoved(long providerId, long readerNativeId, Collection<Long> repositoryNativeIds) {
        if (!repositoryNativeIds.isEmpty()) {
            resourceReaderRepository.forgetReader(providerId, repositoryNativeIds.toArray(Long[]::new), readerNativeId);
        }
    }

    /**
     * The provider removed access, such as a team's, and the stored rows cannot show whom it reached. Every monitor of
     * the repository stops trusting its listing until the next one.
     *
     * <p>No write check: a webhook reports this outside a sync, and the answer only takes access away.
     */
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

    /** Stores the error of this pass, or removes only that pass's error. */
    @Transactional
    public void updateSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
        writeCheck.checkWithConnection();
        storeSyncError(syncTargetId, pass, error);
    }

    private void storeSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
        if (monitorForRun(syncTargetId).isEmpty()) return;
        switch (pass) {
            case RECENT -> repositoryToMonitorRepository.updateRecentSyncError(syncTargetId, error);
            case HISTORICAL_BACKFILL ->
                repositoryToMonitorRepository.updateHistoricalBackfillSyncError(syncTargetId, error);
        }
    }

    /** Reserves the due check of a missing repository. A repository that is not missing is never deferred. */
    @Transactional
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        if (!isRepositoryUnavailable(scopeId, syncTargetId)
                || monitorForRun(syncTargetId).isEmpty()) {
            return false;
        }
        Instant now = Instant.now();
        return repositoryToMonitorRepository.reserveUnavailableRecheck(
                        scopeId, syncTargetId, now, now.plus(Duration.ofDays(1)))
                == 0;
    }

    /** Backfills must not read such a repository until its check finds it again. */
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return repositoryToMonitorRepository.existsByWorkspaceIdAndIdAndUnavailableSinceIsNotNull(
                scopeId, syncTargetId);
    }

    /** An attempt that failed for another reason than a missing repository is repeated as usual. */
    @Transactional
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        if (monitorForRun(syncTargetId).isPresent())
            repositoryToMonitorRepository.retryUnavailable(scopeId, syncTargetId);
    }

    /** A sync that an admin starts may check the missing repositories at once. */
    @Transactional
    public void recheckUnavailableRepositories(Long scopeId) {
        writeCheck.checkWithConnection();
        var held = SyncRunFence.current();
        for (var source : sources.activeSources(scopeId)) {
            if (held.isPresent() && held.orElseThrow().connectionId() != source.connectionId()) continue;
            SyncRunFence.requireSource(scopeId, source.fencingToken());
            repositoryToMonitorRepository.recheckUnavailable(scopeId, source.connectionId());
        }
    }

    /** Take this before the listing and return it with the result. */
    public ConnectionFencingToken beginListing(long workspaceId, IntegrationKind kind) {
        var source = source(workspaceId, kind).orElseThrow(() -> new ConnectionEndedException(workspaceId));
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        return source.fencingToken();
    }

    /** When the sync last read the parts that belong to the whole account. */
    @Transactional(readOnly = true)
    public Optional<SyncMetadata> getSyncMetadata(Long scopeId, ConnectionFencingToken source) {
        SyncRunFence.requireSource(scopeId, source);
        var active = sources.findActive(scopeId, source.connectionId())
                .filter(connection -> connection.fencingToken().equals(source))
                .orElseThrow(() -> new ConnectionEndedException(scopeId));
        return workspaces
                .find(scopeId)
                .flatMap(workspace -> Optional.ofNullable(active.accountPath())
                        .map(login -> toSyncMetadata(workspace, login, states.times(scopeId, source))));
    }

    /**
     * The account owns the repositories, even when the workspace has no linked organization. A personal account has no
     * teams to sync.
     */
    private static SyncMetadata toSyncMetadata(
            SyncedWorkspace workspace, String orgLogin, WorkspaceSyncStates.Times times) {
        return new SyncMetadata(
                workspace.id(),
                workspace.displayName(),
                orgLogin,
                times.organizationId(),
                times.issueTypes(),
                times.issueDependencies(),
                times.subIssues());
    }

    /**
     * Records when the sync read a part that belongs to the whole account. No write check: the grant that
     * started the listing guards this write, which fails if the connection ended or changed since.
     */
    @Transactional
    public void updateScopeSyncTimestamp(
            Long scopeId, ConnectionFencingToken source, WorkspaceSyncStates.Part part, Instant syncedAt) {
        states.recordSynced(scopeId, source, part, syncedAt);
    }

    @Transactional(readOnly = true)
    public Optional<SyncTarget> findSyncTargetById(Long syncTargetId) {
        return repositoryToMonitorRepository.findById(syncTargetId).flatMap(this::target);
    }

    /**
     * Opens a complete backfill again. The times of the recent sync do not change. Coverage that is known to be incomplete
     * may be repaired even when an earlier repair of the row count left a gap.
     */
    @Transactional
    public Optional<SyncTarget> restartCompletedBackfill(
            long workspaceId,
            long syncTargetId,
            int providerCount,
            long storedCount,
            boolean repairIncompleteCoverage) {
        writeCheck.checkWithConnection();
        if (monitorForRun(syncTargetId).isEmpty()
                || repositoryToMonitorRepository.restartCompletedBackfill(
                                workspaceId, syncTargetId, providerCount, storedCount, repairIncompleteCoverage)
                        == 0) {
            return Optional.empty();
        }
        return repositoryToMonitorRepository.findById(syncTargetId).flatMap(this::target);
    }

    public static boolean hasMaterialGap(long stored, long expected) {
        return expected - stored >= MINIMUM_GAP && stored < expected * 0.8;
    }

    /** A value of null keeps what is stored. The checkpoint counts down from the high water mark to 0. */
    @Transactional
    public void updateBackfillState(
            Long syncTargetId,
            SyncCursorKind kind,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        writeCheck.checkWithConnection();
        updateMonitor(syncTargetId, "backfill state", rtm -> {
            switch (kind) {
                case ISSUE -> {
                    if (highWaterMark != null) rtm.setIssueBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) rtm.setIssueBackfillCheckpoint(checkpoint);
                }
                case PULL_REQUEST -> {
                    if (highWaterMark != null) rtm.setPullRequestBackfillHighWaterMark(highWaterMark);
                    if (checkpoint != null) rtm.setPullRequestBackfillCheckpoint(checkpoint);
                }
            }
            if (lastRunAt != null) rtm.setBackfillLastRunAt(lastRunAt);
        });
    }

    /** Skips a monitor that is gone: an admin can remove a repository while its sync runs. */
    private void updateMonitor(Long syncTargetId, String what, Consumer<RepositoryToMonitor> change) {
        var monitor = monitorForRun(syncTargetId).orElse(null);
        if (monitor == null) {
            log.debug("Skipped {} update: reason=syncTargetNotFound, syncTargetId={}", what, syncTargetId);
            return;
        }
        change.accept(monitor);
        repositoryToMonitorRepository.save(monitor);
    }

    /** The provider no longer has the repository, so the sync stops trying it. */
    @Transactional
    public void removeSyncTarget(Long syncTargetId) {
        writeCheck.checkWithConnection();
        removeMonitor(syncTargetId, true);
    }

    private void removeMonitor(Long syncTargetId, boolean releasingScope) {
        monitorForRun(syncTargetId).ifPresent(monitor -> {
            List<Long> repositoryIds = repositoryToMonitorRepository.findSourceRepositoryIdsForRemoval(syncTargetId);
            repositoryToMonitorRepository.delete(monitor);
            repositoryToMonitorRepository.flush();
            monitorEvents.removed(monitor, repositoryIds, releasingScope);
        });
    }

    /**
     * Merges two monitors of one connection that name the same repository. The kept one keeps its state and takes over the
     * choice of reviews of the other one, which is removed. Nothing happens unless both have equal generated paths.
     *
     * @return whether the duplicate was merged
     */
    @Transactional
    public boolean mergeSyncTarget(Long keptSyncTargetId, Long duplicateSyncTargetId) {
        writeCheck.checkWithConnection();
        RepositoryToMonitor kept = monitorForRun(keptSyncTargetId).orElse(null);
        RepositoryToMonitor duplicate = monitorForRun(duplicateSyncTargetId).orElse(null);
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

    /**
     * Gives the monitor the name that the provider reports now, after a rename or a transfer, and only if the provider's
     * id is still the same. It never renames by name alone. A monitor that is gone is no error.
     */
    @Transactional
    public void reconcileSyncTargetIdentity(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        writeCheck.checkWithConnection();
        reconcileSyncTargetInTransaction(syncTargetId, resolvedNativeId, resolvedNameWithOwner);
    }

    private void reconcileSyncTargetInTransaction(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        if (syncTargetId == null) {
            return;
        }
        locked(syncTargetId, null).ifPresent(rtm -> {
            SyncRunFence.requireTarget(rtm.getWorkspaceId(), rtm.getConnectionId());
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
            monitorEvents.confirmed(rtm, repositoryIds);
        });
    }

    /**
     * The same for every monitor of this repository, after a webhook, which names no monitor and can concern several
     * workspaces.
     */
    @Transactional
    public void reconcileSyncTargetsForRepository(
            long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        writeCheck.checkWithConnection();
        if (nativeId == null || newNameWithOwner == null || newNameWithOwner.isBlank()) {
            return;
        }
        // Shared repositories mean N monitors for one nativeId on this provider — re-key each,
        // reusing the single
        // re-key/consumer-refresh body so webhook healing and reconcile healing cannot diverge.
        for (RepositoryToMonitor rtm :
                repositoryToMonitorRepository.findByNativeIdsOnSourceProvider(List.of(nativeId), providerId)) {
            var run = SyncRunFence.current();
            if (run.isPresent() && run.orElseThrow().connectionId() != rtm.getConnectionId()) continue;
            reconcileSyncTargetInTransaction(rtm.getId(), nativeId, newNameWithOwner);
        }
    }

    /** Opens or moves the recent window, or closes it with null. */
    @Transactional
    public void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        writeCheck.checkWithConnection();
        String cursor = window == null ? null : window.resumeCursor();
        Instant startedAt = window == null ? null : window.startedAt();
        updateMonitor(syncTargetId, "recent window", rtm -> {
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
        });
    }

    /**
     * Stores where an interrupted sync goes on, or null when it is complete. Call it in the transaction that stores the
     * rows of the page.
     */
    @Transactional
    public void updateSyncCursor(Long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        writeCheck.checkWithConnection();
        updateMonitor(syncTargetId, "sync cursor", rtm -> {
            switch (kind) {
                case ISSUE -> rtm.setIssueSyncCursor(cursor);
                case PULL_REQUEST -> rtm.setPullRequestSyncCursor(cursor);
            }
        });
    }

    private List<SourceScope> syncScopes(IntegrationKind kind) {
        var run = SyncRunFence.current();
        if (run.isPresent()) {
            var held = run.orElseThrow();
            return syncScope(held.workspaceId(), kind, held.connectionId()).stream()
                    .toList();
        }
        return workspaces.teams().stream()
                .filter(SyncedWorkspace::active)
                .flatMap(ws -> sources.activeSources(ws.id()).stream()
                        .filter(source -> source.kind().equals(kind))
                        .filter(this::eligible)
                        .map(source -> new SourceScope(ws, source)))
                .toList();
    }

    private boolean eligible(ActiveConnection source) {
        return workspaceScopeFilter.isWorkspaceAllowed(source.accountPath()) && syncable(source);
    }

    private Optional<SourceScope> syncScope(long workspaceId, IntegrationKind kind, @Nullable Long connectionId) {
        return workspaces
                .find(workspaceId)
                .filter(SyncedWorkspace::active)
                .flatMap(ws -> (connectionId == null
                                ? source(workspaceId, kind)
                                : exactSource(workspaceId, connectionId, kind))
                        .filter(this::eligible)
                        .map(source -> new SourceScope(ws, source)));
    }

    private List<RepositoryToMonitor> allowedMonitors(SourceScope scope) {
        var source = scope.source();
        long workspaceId = scope.workspace().id();
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        return repositoryToMonitorRepository
                .findByWorkspaceIdAndConnectionId(workspaceId, source.connectionId())
                .stream()
                .filter(monitor -> workspaceScopeFilter.mayMonitor(
                        source.accountPath(), source, monitor.getNameWithOwner(), monitor.getNativeId()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SyncTarget> getSyncTargetsForScope(Long scopeId, IntegrationKind kind) {
        return syncScope(scopeId, kind, null).map(this::targets).orElse(List.of());
    }

    /**
     * One session for each connection of this kind that can sync, with its repositories. A connection whose credential no
     * key of this server reads is left out, so that the others still sync.
     */
    @Transactional(readOnly = true)
    public List<SyncSession> getSyncSessions(IntegrationKind kind) {
        return syncScopes(kind).stream()
                .<SyncSession>mapMulti((selected, result) -> {
                    try {
                        session(selected).ifPresent(result);
                    } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
                        log.error(
                                "Skipping connection from sync enumeration: reason=credentialUnreadable,"
                                        + " workspaceId={}, connectionId={}, kind={}",
                                selected.workspace().id(),
                                selected.source().connectionId(),
                                kind);
                    }
                })
                .toList();
    }

    /**
     * The session of the running job, or of the only connection of this kind outside a job. Unlike the list, this throws
     * if no key of this server reads the stored credential.
     */
    @Transactional(readOnly = true)
    public Optional<SyncSession> getSyncSession(Long scopeId, IntegrationKind kind) {
        return syncScope(scopeId, kind, null).flatMap(this::session);
    }

    private Optional<SyncSession> session(SourceScope selected) {
        var workspace = selected.workspace();
        var source = selected.source();
        String login = source.accountPath();
        if (login == null) return Optional.empty();
        long workspaceId = workspace.id();
        List<SyncTarget> syncTargets = targets(selected);
        // Discovery can take time. Do not start a session if its source changed while we read the monitors.
        if (sources.findActive(workspaceId, source.connectionId())
                .filter(source::equals)
                .isEmpty()) return Optional.empty();
        Long installationId = InstallationFacts.installationOf(source).orElse(null);
        SyncContextProvider.SyncContext syncContext = new SyncContextProvider.SyncContext(
                workspaceId, workspace.slug(), workspace.displayName(), installationId);

        return Optional.of(new SyncSession(
                workspaceId,
                workspace.slug(),
                workspace.displayName(),
                login,
                installationId,
                source.serverUrl(),
                syncTargets,
                syncContext,
                source.connectionId()));
    }

    private List<SyncTarget> targets(SourceScope selected) {
        return allowedMonitors(selected).stream()
                .flatMap(monitor -> target(monitor).stream())
                .toList();
    }

    /** Empty if the monitor has no active connection. Throws if no key of this server reads the stored token. */
    private Optional<SyncTarget> target(RepositoryToMonitor rtm) {
        long workspaceId = rtm.getWorkspaceId();
        var source = sources.findActive(workspaceId, rtm.getConnectionId()).orElse(null);
        if (source == null || source.connectionId() != rtm.getConnectionId()) return Optional.empty();
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        // No call to the provider would work without the token, so an unreadable one ends the read of this connection.
        if (source.authMode() == AuthMode.ACCESS_TOKEN) connectionStatus.hasToken(workspaceId, source.connectionId());

        return Optional.of(new SyncTarget(
                rtm.getId(),
                workspaceId,
                InstallationFacts.installationOf(source).orElse(null),
                source.authMode(),
                rtm.getNameWithOwner(),
                rtm.getLabelsSyncedAt(),
                rtm.getMilestonesSyncedAt(),
                rtm.getIssuesSyncedAt(),
                rtm.getPullRequestsSyncedAt(),
                rtm.getCollaboratorsSyncedAt(),
                rtm.getRepositorySyncedAt(),
                rtm.getRecentSyncError(),
                rtm.getIssueBackfillHighWaterMark(),
                rtm.getIssueBackfillCheckpoint(),
                rtm.getPullRequestBackfillHighWaterMark(),
                rtm.getPullRequestBackfillCheckpoint(),
                rtm.getBackfillLastRunAt(),
                rtm.getIssueSyncCursor(),
                rtm.getPullRequestSyncCursor(),
                recentWindow(rtm.getIssueRecentCursor(), rtm.getIssueRecentWindowStart()),
                recentWindow(rtm.getPullRequestRecentCursor(), rtm.getPullRequestRecentWindowStart()),
                rtm.getNativeId()));
    }

    private static @Nullable RecentWindow recentWindow(@Nullable String cursor, @Nullable Instant startedAt) {
        return cursor == null || startedAt == null ? null : new RecentWindow(cursor, startedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt) {
        SyncRunFence.requireTarget(workspaceId, connectionId);
        return syncScope(workspaceId, kind, connectionId).stream()
                .flatMap(selected -> allowedMonitors(selected).stream())
                .filter(monitor -> waitsForRead(monitor, jobStartedAt))
                .flatMap(monitor -> target(monitor).stream())
                .toList();
    }

    private static boolean waitsForRead(RepositoryToMonitor monitor, @Nullable Instant jobStartedAt) {
        Instant completion = monitor.getRepositorySyncedAt();
        String error = monitor.getRecentSyncError();
        if (jobStartedAt != null && completion != null && !completion.isBefore(jobStartedAt)) {
            // The adapter can still need to finish a later step or report a saved warning.
            return true;
        }
        if (error != null || monitor.getUnavailableSince() != null) return false;
        Instant issues = monitor.getIssuesSyncedAt();
        Instant pulls = monitor.getPullRequestsSyncedAt();
        if (issues == null || pulls == null) return true;
        return completion == null || issues.isAfter(completion) || pulls.isAfter(completion);
    }

    @Override
    @Transactional
    public void finishRecentRead(Long syncTargetId, Instant readAt, @Nullable String error) {
        writeCheck.checkWithConnection();
        storeSyncTimestamp(syncTargetId, SyncType.FULL_REPOSITORY, readAt);
        storeSyncError(syncTargetId, SyncPass.RECENT, error);
    }

    private record SourceScope(SyncedWorkspace workspace, ActiveConnection source) {}

    /**
     * The repositories that one connection syncs.
     *
     * @param accountLogin   confirmed login or group path of this connection
     * @param installationId null if the connection uses a stored token
     */
    public record SyncSession(
            Long scopeId,
            String slug,
            String displayName,
            String accountLogin,
            @Nullable Long installationId,
            @Nullable String serverUrl,
            List<SyncTarget> syncTargets,
            SyncContextProvider.SyncContext syncContext,
            long connectionId) {}

    /** When the sync last read the parts that belong to the whole account of a connection. */
    public record SyncMetadata(
            Long scopeId,
            String displayName,
            String organizationLogin,
            @Nullable Long organizationId,
            @Nullable Instant issueTypesSyncedAt,
            @Nullable Instant issueDependenciesSyncedAt,
            @Nullable Instant subIssuesSyncedAt) {
        private static final long SECONDS_PER_MINUTE = 60L;

        public boolean needsIssueTypesSync(int cooldownMinutes) {
            return needsSync(issueTypesSyncedAt, cooldownMinutes);
        }

        public boolean needsIssueDependenciesSync(int cooldownMinutes) {
            return needsSync(issueDependenciesSyncedAt, cooldownMinutes);
        }

        public boolean needsSubIssuesSync(int cooldownMinutes) {
            return needsSync(subIssuesSyncedAt, cooldownMinutes);
        }

        private static boolean needsSync(@Nullable Instant lastSyncedAt, int cooldownMinutes) {
            return (lastSyncedAt == null
                    || lastSyncedAt.isBefore(Instant.now().minusSeconds(cooldownMinutes * SECONDS_PER_MINUTE)));
        }
    }

    /**
     * A recent sync window that one run could not read to its end.
     *
     * @param resumeCursor where the next run resumes the provider's newest-first list
     * @param startedAt    when the window started; the watermark moves here once the window is read
     */
    public record RecentWindow(String resumeCursor, Instant startedAt) {}

    /**
     * A repository that a workspace syncs.
     *
     * @param installationId null if the connection uses a stored token
     * @param issueBackfillHighWaterMark the highest number when the backfill started; the checkpoint counts down to 0
     * @param nativeId the provider's own id. It stays the same after a rename or a transfer, so the sync finds the
     *     repository by it. A missing name alone never proves that stored work can be deleted
     */
    public record SyncTarget(
            Long id,
            Long scopeId,
            @Nullable Long installationId,
            AuthMode authMode,
            String repositoryNameWithOwner,
            @Nullable Instant lastLabelsSyncedAt,
            @Nullable Instant lastMilestonesSyncedAt,
            @Nullable Instant lastIssuesSyncedAt,
            @Nullable Instant lastPullRequestsSyncedAt,
            @Nullable Instant lastCollaboratorsSyncedAt,
            @Nullable Instant lastFullSyncAt,
            @Nullable String recentSyncError,
            @Nullable Integer issueBackfillHighWaterMark,
            @Nullable Integer issueBackfillCheckpoint,
            @Nullable Integer pullRequestBackfillHighWaterMark,
            @Nullable Integer pullRequestBackfillCheckpoint,
            @Nullable Instant backfillLastRunAt,
            @Nullable String issueSyncCursor,
            @Nullable String pullRequestSyncCursor,
            @Nullable RecentWindow issueRecentWindow,
            @Nullable RecentWindow pullRequestRecentWindow,
            Long nativeId) {
        /** A complete outcome from this job can be used again after a takeover. */
        public boolean readSince(@Nullable Instant start) {
            return start != null && lastFullSyncAt != null && !lastFullSyncAt.isBefore(start);
        }

        /** A watermark can be saved before the repository repairs and outcome. */
        public boolean hasUnfinishedRecentRead() {
            return lastFullSyncAt == null
                    || issueRecentWindow != null
                    || pullRequestRecentWindow != null
                    || lastIssuesSyncedAt == null
                    || lastPullRequestsSyncedAt == null
                    || lastIssuesSyncedAt.isAfter(lastFullSyncAt)
                    || lastPullRequestsSyncedAt.isAfter(lastFullSyncAt);
        }

        /** @return true if issue backfill has been initialized (high water mark captured) */
        public boolean isIssueBackfillInitialized() {
            return issueBackfillHighWaterMark != null;
        }

        /** @return true if pull request backfill has been initialized (high water mark captured) */
        public boolean isPullRequestBackfillInitialized() {
            return pullRequestBackfillHighWaterMark != null;
        }

        public boolean isBackfillInitialized() {
            return isIssueBackfillInitialized() || isPullRequestBackfillInitialized();
        }

        public boolean isIssueBackfillComplete() {
            return (isIssueBackfillInitialized()
                    && (Integer.valueOf(0).equals(issueBackfillHighWaterMark)
                            || (issueBackfillCheckpoint != null && issueBackfillCheckpoint <= 0)));
        }

        public boolean isPullRequestBackfillComplete() {
            return (isPullRequestBackfillInitialized()
                    && (Integer.valueOf(0).equals(pullRequestBackfillHighWaterMark)
                            || (pullRequestBackfillCheckpoint != null && pullRequestBackfillCheckpoint <= 0)));
        }

        public boolean isBackfillComplete() {
            return isIssueBackfillComplete() && isPullRequestBackfillComplete();
        }

        /** @return number of issues remaining to backfill */
        public int getIssueBackfillRemaining() {
            if (issueBackfillHighWaterMark == null || issueBackfillHighWaterMark == 0) return 0;
            if (issueBackfillCheckpoint == null) return issueBackfillHighWaterMark;
            return Math.max(0, issueBackfillCheckpoint);
        }

        /** @return number of pull requests remaining to backfill */
        public int getPullRequestBackfillRemaining() {
            if (pullRequestBackfillHighWaterMark == null || pullRequestBackfillHighWaterMark == 0) return 0;
            if (pullRequestBackfillCheckpoint == null) return pullRequestBackfillHighWaterMark;
            return Math.max(0, pullRequestBackfillCheckpoint);
        }

        public int getBackfillRemaining() {
            return getIssueBackfillRemaining() + getPullRequestBackfillRemaining();
        }
    }

    public enum SyncPass {
        RECENT,
        HISTORICAL_BACKFILL,
    }

    /** The parts of a repository whose last read is stored. {@link WorkspaceSyncStates.Part} has those of an account. */
    public enum SyncType {
        LABELS,
        MILESTONES,
        ISSUES,
        PULL_REQUESTS,
        COLLABORATORS,
        FULL_REPOSITORY,
    }
}
