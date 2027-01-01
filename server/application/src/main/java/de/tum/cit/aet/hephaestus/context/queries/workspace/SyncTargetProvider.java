package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolSyncTargets;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.queries.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The repositories that each workspace syncs, and what the sync stores about them: when each part was read, how far a
 * backfill got, which repository is missing upstream and who can read it. A sync target is one monitored repository.
 * Each tool stores its own in its {@link ToolSyncTargets}. What holds for all of them is here.
 *
 * <p>A write checks first that the running sync still holds its job and its connection ({@link SyncRunWriteCheck}). A
 * public write without this check says why.
 */
@Component
public class SyncTargetProvider implements RecentRepositoryReads {

    private static final Logger log = LoggerFactory.getLogger(SyncTargetProvider.class);
    private static final int MINIMUM_GAP = 20;

    private final SyncedWorkspaces workspaces;
    private final WorkspaceSyncStates states;
    private final List<ToolSyncTargets> tools;
    private final RepositoryMonitors monitors;
    private final Removals removals;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;
    private final SyncRunWriteCheck writeCheck;
    private final RepositoryMonitorEvents monitorEvents;
    private final RepositorySourceLocks connectionLocks;
    private final MeterRegistry meterRegistry;

    public SyncTargetProvider(
            SyncedWorkspaces workspaces,
            WorkspaceSyncStates states,
            List<ToolSyncTargets> tools,
            RepositoryMonitors monitors,
            Removals removals,
            WorkspaceScopeFilter workspaceScopeFilter,
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            SyncRunWriteCheck writeCheck,
            RepositoryMonitorEvents monitorEvents,
            MeterRegistry meterRegistry,
            RepositorySourceLocks connectionLocks) {
        this.connectionLocks = connectionLocks;
        this.meterRegistry = meterRegistry;
        this.workspaces = workspaces;
        this.states = states;
        this.tools = List.copyOf(tools);
        this.monitors = monitors;
        this.removals = removals;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.writeCheck = writeCheck;
        this.monitorEvents = monitorEvents;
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

    /** One stored sync target, and the tool that has it. */
    private record Held(ToolSyncTargets tool, SyncTarget target) {}

    private Optional<Held> find(long syncTargetId) {
        return tools.stream()
                .flatMap(tool -> tool.find(syncTargetId).map(target -> new Held(tool, target)).stream())
                .findFirst();
    }

    /** As {@link #find}. The running sync must be of the target's connection. */
    private Optional<Held> held(long syncTargetId) {
        var found = find(syncTargetId);
        found.ifPresent(row ->
                SyncRunFence.requireTarget(row.target().scopeId(), row.target().connectionId()));
        return found;
    }

    /** Skips a target that is gone: an admin can remove a repository while its sync runs. */
    private void store(long syncTargetId, String what, Consumer<ToolSyncTargets> change) {
        held(syncTargetId)
                .ifPresentOrElse(
                        row -> change.accept(row.tool()),
                        () -> log.debug(
                                "Skipped {} update: reason=syncTargetNotFound, syncTargetId={}", what, syncTargetId));
    }

    @Transactional
    public void updateSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        writeCheck.checkWithConnection();
        store(syncTargetId, "sync timestamp", tool -> tool.recordRead(syncTargetId, syncType, syncedAt));
    }

    /** Takes the generation of the monitor and the database time before the provider is asked. */
    public ReadersRead beginReadersProof(Long scopeId, Long syncTargetId, long repositoryNativeId, long serverId) {
        var row = held(syncTargetId)
                .filter(found -> found.target().scopeId().equals(scopeId)
                        && found.target().nativeId() == repositoryNativeId)
                .orElse(null);
        if (row == null) return new ReadersRead(scopeId, syncTargetId, repositoryNativeId, serverId, -1, Instant.EPOCH);
        var batch = row.tool().capture(scopeId, serverId, row.target().connectionId(), syncTargetId);
        var read = batch.forRepository(repositoryNativeId);
        return read.syncTargetId() != null
                ? read
                : new ReadersRead(
                        scopeId,
                        syncTargetId,
                        repositoryNativeId,
                        serverId,
                        -1,
                        batch.requestedAt(),
                        batch.credential());
    }

    @Transactional
    public void recordRepositoryLoss(ReadersRead read) {
        writeCheck.checkWithConnection();
        var credential = read.credential();
        if (credential != null) SyncRunFence.requireTarget(read.scopeId(), credential.connectionId());
        Long syncTargetId = read.syncTargetId();
        if (syncTargetId != null) find(syncTargetId).ifPresent(row -> row.tool().recordLoss(read));
    }

    /**
     * Whether the readers of this monitor need a listing now: no listing proves them, or its proof is older than
     * {@code renewAfter}.
     */
    @Transactional(readOnly = true)
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return find(syncTargetId)
                .filter(row -> row.tool().listingDue(scopeId, syncTargetId, now.minus(renewAfter)))
                .isPresent();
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
                ? admitted(read.serverId(), listed.readerNativeIds())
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
                                read.serverId(),
                                credential.connectionId(),
                                credential.generation(),
                                credential.lifecycleGeneration())
                        .filter(answer -> answer.access().permitsListing(credential.accessGeneration()))
                        .isEmpty()) return;
        boolean applied = find(monitorId)
                .filter(row -> row.tool().storeReaders(read, outcome, admitted))
                .isPresent();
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
    private List<Long> admitted(long serverId, Set<Long> readerNativeIds) {
        List<Long> sorted = readerNativeIds.stream().sorted().toList();
        if (sorted.isEmpty()
                || removals.holdForWrite(sorted.stream()
                        .map(reader -> identity(serverId, reader))
                        .toList())) {
            return sorted;
        }
        return sorted.stream()
                .filter(reader -> removals.holdForWrite(List.of(identity(serverId, reader))))
                .toList();
    }

    private static PersonIdentity identity(long serverId, long readerNativeId) {
        return new PersonIdentity(serverId, Long.toString(readerNativeId), null);
    }

    /** Stores the error of this pass, or removes only that pass's error. */
    @Transactional
    public void updateSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
        writeCheck.checkWithConnection();
        store(syncTargetId, "sync error", tool -> tool.recordError(syncTargetId, pass, error));
    }

    /** Reserves the due check of a missing repository. A repository that is not missing is never deferred. */
    @Transactional
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        var row = held(syncTargetId).orElse(null);
        if (row == null || !row.tool().isUnavailable(scopeId, syncTargetId)) return false;
        Instant now = Instant.now();
        return !row.tool().reserveCheck(scopeId, syncTargetId, now, now.plus(Duration.ofDays(1)));
    }

    /** Backfills must not read such a repository until its check finds it again. */
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return tools.stream().anyMatch(tool -> tool.isUnavailable(scopeId, syncTargetId));
    }

    /** An attempt that failed for another reason than a missing repository is repeated as usual. */
    @Transactional
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        held(syncTargetId).ifPresent(row -> row.tool().checkAgain(scopeId, syncTargetId));
    }

    /** A sync that an admin starts may check the missing repositories at once. */
    @Transactional
    public void recheckUnavailableRepositories(Long scopeId) {
        writeCheck.checkWithConnection();
        var held = SyncRunFence.current();
        for (var source : sources.activeSources(scopeId)) {
            if (held.isPresent() && held.orElseThrow().connectionId() != source.connectionId()) continue;
            SyncRunFence.requireSource(scopeId, source.fencingToken());
            tools.forEach(tool -> tool.checkAllAgain(scopeId, source.connectionId()));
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
        return readable(syncTargetId);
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
        boolean restarted = held(syncTargetId)
                .filter(row -> row.tool()
                        .restartBackfill(
                                workspaceId, syncTargetId, providerCount, storedCount, repairIncompleteCoverage))
                .isPresent();
        return restarted ? readable(syncTargetId) : Optional.empty();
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
        store(
                syncTargetId,
                "backfill state",
                tool -> tool.recordBackfill(syncTargetId, kind, highWaterMark, checkpoint, lastRunAt));
    }

    /** The provider no longer has the repository, so the sync stops trying it. */
    @Transactional
    public void removeSyncTarget(Long syncTargetId) {
        writeCheck.checkWithConnection();
        held(syncTargetId).map(Held::target).ifPresent(target -> {
            List<Long> repositoryIds = monitors.removalRepositoryIds(syncTargetId);
            monitors.remove(target.scopeId(), syncTargetId);
            monitorEvents.removed(target.scopeId(), target.connectionId(), syncTargetId, repositoryIds);
        });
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
            @Nullable Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        if (syncTargetId == null) return;
        var target = tools.stream()
                .flatMap(tool -> tool.lock(syncTargetId).stream())
                .findFirst()
                .orElse(null);
        if (target == null) return;
        long workspaceId = target.scopeId();
        SyncRunFence.requireTarget(workspaceId, target.connectionId());
        if (!target.nativeId().equals(resolvedNativeId)) return;
        String name = target.repositoryNameWithOwner();
        if (resolvedNameWithOwner != null && !resolvedNameWithOwner.isBlank() && !resolvedNameWithOwner.equals(name)) {
            boolean taken = monitors.findAt(workspaceId, target.connectionId(), resolvedNameWithOwner)
                    .filter(other -> other.id() != syncTargetId)
                    .isPresent();
            if (taken) {
                log.warn(
                        "Skipped repository monitor re-key: reason=nameHeldByAnotherMonitor, workspaceId={},"
                                + " syncTargetId={}, nativeId={}",
                        workspaceId,
                        syncTargetId,
                        target.nativeId());
            } else {
                log.info(
                        "Re-keying repository monitor after upstream"
                                + " rename/transfer: syncTargetId={}, oldName={},"
                                + " newName={}, nativeId={}",
                        syncTargetId,
                        sanitizeForLog(name),
                        sanitizeForLog(resolvedNameWithOwner),
                        target.nativeId());
                monitors.rename(workspaceId, syncTargetId, resolvedNameWithOwner);
            }
        }
        monitorEvents.confirmed(workspaceId, target.connectionId(), monitors.repositoryIds(syncTargetId));
    }

    /**
     * The same for every monitor of this repository, after a webhook, which names no monitor and can concern several
     * workspaces.
     */
    @Transactional
    public void reconcileSyncTargetsForRepository(
            long serverId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        writeCheck.checkWithConnection();
        if (nativeId == null || newNameWithOwner == null || newNameWithOwner.isBlank()) {
            return;
        }
        // The body of the single target, so that a webhook and a sync give a moved repository its name in one way.
        var run = SyncRunFence.current();
        tools.stream()
                .flatMap(tool -> tool.ofRepository(serverId, nativeId).stream())
                .filter(target -> run.isEmpty() || run.orElseThrow().connectionId() == target.connectionId())
                .forEach(target -> reconcileSyncTargetInTransaction(target.id(), nativeId, newNameWithOwner));
    }

    /** Opens or moves the recent window, or closes it with null. */
    @Transactional
    public void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        writeCheck.checkWithConnection();
        store(syncTargetId, "recent window", tool -> tool.recordRecentWindow(syncTargetId, kind, window));
    }

    /**
     * Stores where an interrupted sync goes on, or null when it is complete. Call it in the transaction that stores the
     * rows of the page.
     */
    @Transactional
    public void updateSyncCursor(Long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        writeCheck.checkWithConnection();
        store(syncTargetId, "sync cursor", tool -> tool.recordCursor(syncTargetId, kind, cursor));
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
                        .filter(this::syncable)
                        .map(source -> new SourceScope(ws, source)))
                .toList();
    }

    private Optional<SourceScope> syncScope(long workspaceId, IntegrationKind kind, @Nullable Long connectionId) {
        return workspaces
                .find(workspaceId)
                .filter(SyncedWorkspace::active)
                .flatMap(ws -> (connectionId == null
                                ? source(workspaceId, kind)
                                : exactSource(workspaceId, connectionId, kind))
                        .filter(this::syncable)
                        .map(source -> new SourceScope(ws, source)));
    }

    /** The repositories of this connection that the server may sync. */
    private List<SyncTarget> allowed(SourceScope scope) {
        var source = scope.source();
        long workspaceId = scope.workspace().id();
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        return tools.stream()
                .flatMap(tool -> tool.ofConnection(workspaceId, source.connectionId()).stream())
                .filter(target ->
                        workspaceScopeFilter.mayMonitor(source, target.repositoryNameWithOwner(), target.nativeId()))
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
        return allowed(selected).stream().filter(this::readable).toList();
    }

    /** Whether the target has an active connection. Throws if no key of this server reads the stored token. */
    private Optional<SyncTarget> readable(long syncTargetId) {
        return find(syncTargetId).map(Held::target).filter(this::readable);
    }

    private boolean readable(SyncTarget target) {
        long workspaceId = target.scopeId();
        var source = sources.findActive(workspaceId, target.connectionId()).orElse(null);
        if (source == null) return false;
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        // No call to the provider would work without the token, so an unreadable one ends the read of this connection.
        if (source.authMode() == AuthMode.ACCESS_TOKEN) connectionStatus.hasToken(workspaceId, source.connectionId());
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt) {
        SyncRunFence.requireTarget(workspaceId, connectionId);
        return syncScope(workspaceId, kind, connectionId).stream()
                .flatMap(selected -> allowed(selected).stream())
                .filter(target -> waitsForRead(target, jobStartedAt))
                .filter(this::readable)
                .toList();
    }

    private static boolean waitsForRead(SyncTarget target, @Nullable Instant jobStartedAt) {
        Instant completion = target.lastFullSyncAt();
        String error = target.recentSyncError();
        if (jobStartedAt != null && completion != null && !completion.isBefore(jobStartedAt)) {
            // The adapter can still need to finish a later step or report a saved warning.
            return true;
        }
        if (error != null || target.unavailableSince() != null) return false;
        Instant issues = target.lastIssuesSyncedAt();
        Instant pulls = target.lastPullRequestsSyncedAt();
        if (issues == null || pulls == null) return true;
        return completion == null || issues.isAfter(completion) || pulls.isAfter(completion);
    }

    @Override
    @Transactional
    public void finishRecentRead(Long syncTargetId, Instant readAt, @Nullable String error) {
        writeCheck.checkWithConnection();
        store(syncTargetId, "recent read", tool -> {
            tool.recordRead(syncTargetId, SyncType.FULL_REPOSITORY, readAt);
            tool.recordError(syncTargetId, SyncPass.RECENT, error);
        });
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
            long connectionId) {
        // A scheduled pass spans workspaces. Bind each session on the thread that opens its transactions.
        public void run(Runnable task) {
            OrganizationJobs.workspace(scopeId).run(task);
        }

        public <T> T call(Supplier<T> task) {
            return OrganizationJobs.workspace(scopeId).call(task::get);
        }
    }

    /** When the sync last read the parts that belong to the whole account of a connection. */
    public record SyncMetadata(
            Long scopeId,
            String displayName,
            String organizationLogin,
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
    public record RecentWindow(String resumeCursor, Instant startedAt) {
        /** The window as it is stored, or null if none is open. */
        public static @Nullable RecentWindow of(@Nullable String cursor, @Nullable Instant startedAt) {
            return cursor == null || startedAt == null ? null : new RecentWindow(cursor, startedAt);
        }
    }

    /**
     * A repository that a workspace syncs.
     *
     * @param unavailableSince since when the provider does not show the repository, or null
     * @param issueBackfillHighWaterMark the highest number when the backfill started; the checkpoint counts down to 0
     * @param nativeId the provider's own id. It stays the same after a rename or a transfer, so the sync finds the
     *     repository by it. A missing name alone never proves that stored work can be deleted
     */
    public record SyncTarget(
            Long id,
            Long scopeId,
            Long connectionId,
            Long nativeId,
            String repositoryNameWithOwner,
            @Nullable Instant lastLabelsSyncedAt,
            @Nullable Instant lastMilestonesSyncedAt,
            @Nullable Instant lastIssuesSyncedAt,
            @Nullable Instant lastPullRequestsSyncedAt,
            @Nullable Instant lastCollaboratorsSyncedAt,
            @Nullable Instant lastFullSyncAt,
            @Nullable Instant unavailableSince,
            @Nullable String recentSyncError,
            @Nullable Integer issueBackfillHighWaterMark,
            @Nullable Integer issueBackfillCheckpoint,
            @Nullable Integer pullRequestBackfillHighWaterMark,
            @Nullable Integer pullRequestBackfillCheckpoint,
            @Nullable Instant backfillLastRunAt,
            @Nullable String issueSyncCursor,
            @Nullable String pullRequestSyncCursor,
            @Nullable RecentWindow issueRecentWindow,
            @Nullable RecentWindow pullRequestRecentWindow) {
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
