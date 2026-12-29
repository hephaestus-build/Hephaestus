package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The single owner of agent sandboxes: it requests a subject's sandbox, answers whether a sandbox's token is still
 * live, and takes a sandbox back. The row is written first and the claim after it, outside any transaction (no
 * network call holds a database connection), so a claim never exists without its row. A row whose claim was never
 * created is taken back by the reaper when the start limit passes.
 */
@NamedInterface(name = "sandbox", propagate = false)
public class AgentSandboxes {

    private static final Logger log = LoggerFactory.getLogger(AgentSandboxes.class);

    /** The sandbox's credential, which the gateway takes ({@link AttemptTokenIssuer#issueForSandbox}). */
    static final String TOKEN_ENV = "HEPHAESTUS_SANDBOX_TOKEN";

    /** The gateway address, as an IP address: the sandbox has no DNS. */
    static final String GATEWAY_ENV = "HEPHAESTUS_GATEWAY_URL";

    /** Keeps a dispatched sandbox's shutdown inside its token's longest life while the request reaches the server. */
    private static final Duration SHUTDOWN_MARGIN = Duration.ofMinutes(1);

    private final AgentSandboxRepository sandboxes;
    private final WorkspaceLocks workspaces;
    private final AgentRuns runs;
    private final SandboxClaims claims;
    private final AttemptTokenIssuer tokens;
    private final TransactionTemplate transactions;
    private final String gatewayUrl;
    private final UnaryOperator<String> resolve;
    private final MeterRegistry meters;
    private final List<Runnable> freed = new CopyOnWriteArrayList<>();

    /** @param resolve the address of a host name, as the server's resolver answers it */
    AgentSandboxes(
            AgentSandboxRepository sandboxes,
            WorkspaceLocks workspaces,
            AgentRuns runs,
            SandboxClaims claims,
            AttemptTokenIssuer tokens,
            TransactionTemplate transactions,
            String gatewayUrl,
            UnaryOperator<String> resolve,
            MeterRegistry meters) {
        this.sandboxes = sandboxes;
        this.workspaces = workspaces;
        this.runs = runs;
        this.claims = claims;
        this.tokens = tokens;
        this.transactions = transactions;
        this.gatewayUrl = gatewayUrl;
        this.resolve = resolve;
        this.meters = meters;
        // Registered at start, so an alert on a count that is still zero has a series to read.
        for (Revocation reason : Revocation.values())
            meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", reason.value());
    }

    /** The workspace is not active, so it gets no sandbox: it is suspended, purged, or being erased. */
    public static final class InactiveWorkspaceException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        InactiveWorkspaceException(long workspaceId) {
            super("Workspace " + workspaceId + " is not active and gets no sandbox");
        }
    }

    /** Why the server takes a live sandbox back before the reaper would. */
    public enum Revocation {
        /** Its network policy did not hold in time, so its driver ran nothing (isolation gate G6). */
        UNISOLATED,
        /** A report draft returned its lease and waits for its next attempt. */
        DRAFT_REQUEUED,
        /** The sandbox token arrived from a different address than the first call. */
        FOREIGN_ADDRESS,
        /** A server of the previous release made the sandbox ready without binding its address. */
        UNBOUND,
        /**
         * Its claim put the run back on a hold, such as a full model pool. The run is not due, so the sandbox would only
         * keep a slot that the dispatch needs, until the reaper's next pass.
         */
        RUN_HELD,
        /**
         * A turn received context or a review claimed the sandbox. The next claim gets a new sandbox so it cannot
         * reuse files or processes from this claim.
         */
        CARRIES_SOURCE;

        /** The reason as the event and the counter name it. */
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** A live sandbox: the caller of a gateway route, or the sandbox that serves a subject now. */
    @NamedInterface(name = "sandbox", propagate = false)
    public record LiveSandbox(UUID id, long workspaceId, String subjectKey, AgentSandboxKind kind) {
        /** The name of its claim, Sandbox and Pod, as its log records and the cluster name it. */
        public String claimName() {
            return AgentSandboxes.claimName(id);
        }

        /** The review subject's identifier; another kind has no review. */
        public @Nullable String reviewId() {
            return kind == AgentSandboxKind.REVIEW && subjectKey.startsWith("review:")
                    ? subjectKey.substring("review:".length())
                    : null;
        }
    }

    /**
     * The subject's live sandbox, or a new one with its claim. A new sandbox and its token end at {@code shutdownAt};
     * the controller deletes it then if nothing did before. Call it outside a transaction: it creates the claim after
     * its row commits.
     */
    public LiveSandbox ensure(long workspaceId, String subjectKey, AgentSandboxKind kind, Instant shutdownAt) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException(
                    "A sandbox is requested outside a transaction, before its claim is created");
        if (!shutdownAt.isAfter(Instant.now())) throw new IllegalArgumentException("shutdownAt must be in the future");
        // A token that outlived its signing key would fail on every gateway call after its server restarted.
        if (shutdownAt.isAfter(Instant.now().plus(tokens.longestSandboxToken())))
            throw new IllegalArgumentException("shutdownAt must not be later than the longest sandbox token");
        UUID id = UUID.randomUUID();
        String claimName = claimName(id);
        // The barrier stays down until the row commits: a migration that starts after it finds the sandbox requested.
        // Its claim may then reach Kubernetes during the migration, as work that started before it, and it leases
        // nothing until the migration ends.
        var requested = Objects.requireNonNull(transactions.execute(status -> {
            if (!sandboxes.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
            // Held until the row commits: an erasure that suspends the workspace waits, and then finds this sandbox
            // to delete; a request after the suspension gets none. An instance-scoped run has no workspace.
            if (workspaceId != AgentRunRef.INSTANCE_SCOPE && !workspaces.holdActive(workspaceId))
                throw new InactiveWorkspaceException(workspaceId);
            return sandboxes
                    .findLive(workspaceId, subjectKey)
                    .map(live -> new Requested(live, false))
                    .or(() -> sandboxes
                            .request(id, workspaceId, subjectKey, kind.name(), claimName, shutdownAt)
                            .map(row -> new Requested(row, true)))
                    // Another replica requested it between the two statements.
                    .or(() -> sandboxes.findLive(workspaceId, subjectKey).map(live -> new Requested(live, false)))
                    .orElseThrow(() ->
                            new IllegalStateException("The subject's sandbox was taken back as it was requested"));
        }));
        var row = requested.row();
        if (requested.created()) {
            try {
                claims.create(new SandboxClaims.Claim(
                        row.getClaimName(),
                        row.getId(),
                        kind,
                        row.getShutdownAt(),
                        Map.of(
                                TOKEN_ENV,
                                tokens.issueForSandbox(row.getId(), workspaceId, subjectKey, row.getShutdownAt()),
                                GATEWAY_ENV,
                                gatewayAddress())));
            } catch (RuntimeException e) {
                // This sandbox only: the reaper may have taken it back already, and a newer one of the subject stays.
                // The reaper deletes whatever part of the claim the API kept.
                try {
                    transactions.executeWithoutResult(status -> sandboxes.releaseSandbox(row.getId(), workspaceId));
                } catch (RuntimeException release) {
                    e.addSuppressed(release);
                }
                throw e;
            }
            // An erasure or a revocation can take the row back while the claim is created, and its release then finds
            // no claim to delete. The token of such a claim names no sandbox, so the claim can read nothing; it goes
            // now, or at the reaper's next tick if this delete fails.
            boolean live = Objects.requireNonNull(
                            transactions.execute(status -> sandboxes.findLive(workspaceId, subjectKey)))
                    .filter(current -> current.getId().equals(row.getId()))
                    .isPresent();
            if (!live) {
                claims.delete(row.getClaimName());
                throw new IllegalStateException("The sandbox was taken back as its claim was created");
            }
            SandboxEvents.event(log.atInfo(), "agent.sandbox.requested", row).log("Sandbox requested");
        }
        return live(row);
    }

    /**
     * The subject's live sandbox, or a new one that ends no later than its token can: the reaper takes it back once its
     * subject has no run left, long before. Call it outside a transaction.
     */
    public LiveSandbox ensure(long workspaceId, String subjectKey, AgentSandboxKind kind) {
        return ensure(
                workspaceId,
                subjectKey,
                kind,
                Instant.now().plus(tokens.longestSandboxToken()).minus(SHUTDOWN_MARGIN));
    }

    /**
     * Runs {@code listener} after each sandbox that this server finished deleting, of any kind: its slot is free for
     * queued work. When several servers delete the same sandbox, only one of them hears it. A listener must return at
     * once.
     */
    public void onFreed(Runnable listener) {
        freed.add(listener);
    }

    /** Physical slots of this kind in every workspace, including sandboxes awaiting deletion. */
    public int live(AgentSandboxKind kind) {
        return sandboxes.countLive(kind.name());
    }

    /** Whether the subject has a live sandbox. */
    public boolean hasLive(long workspaceId, String subjectKey) {
        return sandboxes.findLive(workspaceId, subjectKey).isPresent();
    }

    /** The subject's sandbox once it made its first call; empty while it starts and when it is taken back. */
    public Optional<UUID> ready(long workspaceId, String subjectKey) {
        return sandboxes
                .findLive(workspaceId, subjectKey)
                .filter(row -> row.getState().equals(AgentSandboxState.READY.name()))
                .map(AgentSandboxRepository.SandboxRow::getId);
    }

    /** The runs among {@code due} whose subject has a live sandbox, read in one statement. */
    public Set<AgentRuns.DueRun> withLive(List<AgentRuns.DueRun> due) {
        if (due.isEmpty()) return Set.of();
        var live = sandboxes
                .findLiveSubjects(
                        due.stream().map(AgentRuns.DueRun::concurrencyKey).toList())
                .stream()
                .map(row -> row.getWorkspaceId() + ":" + row.getSubjectKey())
                .collect(Collectors.toSet());
        return due.stream()
                .filter(run -> live.contains(run.run().workspaceId() + ":" + run.concurrencyKey()))
                .collect(Collectors.toSet());
    }

    /** The result of checking a verified token against the live sandbox and its address. */
    @NamedInterface(name = "sandbox", propagate = false)
    public record Authentication(Optional<LiveSandbox> sandbox, boolean foreignAddress) {}

    /**
     * The sandbox that a valid token names, while it is live and before its shutdown. The gateway asks for every
     * request, so a token stops working as soon as its sandbox is taken back. The first call sets its address and
     * makes it {@code READY}. A later call from a different address takes the sandbox back.
     */
    public Authentication authenticate(SandboxJwt token, String address) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var live = sandboxes
                    .markReady(token.sandboxId(), token.workspaceId(), token.subjectKey(), address)
                    .or(() -> sandboxes.findReady(token.sandboxId(), token.workspaceId(), token.subjectKey(), address))
                    .map(AgentSandboxes::live);
            if (live.isPresent()) return new Authentication(live, false);

            var other = sandboxes.lockReadyFromAnotherAddress(
                    token.sandboxId(), token.workspaceId(), token.subjectKey(), address);
            other.ifPresent(row -> {
                String bound = row.getAddress();
                if (bound == null) {
                    revoke(live(row), Revocation.UNBOUND);
                    return;
                }
                revoke(live(row), Revocation.FOREIGN_ADDRESS);
                TransactionCallbacks.afterCommit(
                        () -> SandboxEvents.event(log.atWarn(), "agent.sandbox.address_mismatch", row)
                                .addKeyValue("sandbox.bound_address", bound)
                                .addKeyValue("sandbox.caller_address", address)
                                .log("Sandbox token used from a different address"));
            });
            // An unbound sandbox is an upgrade's leftover, not a token from another address: a plain refusal.
            return new Authentication(
                    Optional.empty(), other.map(row -> row.getAddress() != null).orElse(false));
        }));
    }

    /** The run's first start, and whether its current physical sandbox served a claim before this one. */
    @NamedInterface(name = "sandbox", propagate = false)
    public record RunStart(Instant startedAt, boolean cold) {}

    public Optional<RunStart> start(LiveSandbox sandbox, AgentRunFence run) {
        if (sandbox.workspaceId() != run.workspaceId()) return Optional.empty();
        return sandboxes
                .findRunStart(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey(), run.runId(), run.epoch())
                .map(start -> new RunStart(start.getStartedAt(), start.getCold()));
    }

    /**
     * Holds a live sandbox until the current transaction commits. With {@code carriesSource}, the transaction also
     * marks that the sandbox receives context or repository content, so it serves no later run ({@link
     * Revocation#CARRIES_SOURCE}). The caller sends the content only after the commit, so a sandbox that got it is
     * always marked. Such a hold takes the row exclusively: two that shared it and then marked it would deadlock.
     */
    public boolean hold(LiveSandbox sandbox, boolean carriesSource) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Holding a sandbox requires a transaction");
        if (!carriesSource)
            return sandboxes
                    .lockLive(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                    .isPresent();
        if (sandboxes
                .lockLiveToMark(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                .isEmpty()) return false;
        sandboxes.markCarriesSource(sandbox.id(), sandbox.workspaceId());
        return true;
    }

    /**
     * Leases the subject's next run of these kinds to its sandbox, while the sandbox is live: one transaction holds the
     * sandbox, so the reaper cannot take it back between the check and the claim. {@code claimed} moves the run's
     * domain row in the same transaction; when it answers false, its kind ended or requeued the run, and the sandbox
     * gets none. A pull takes the sandbox write lock without waiting, so two pulls cannot hold shared locks while
     * their run claims wait on each other. A lease is a use of the sandbox.
     */
    public Optional<AgentRunLease> lease(
            LiveSandbox sandbox, Set<AgentRunKind> kinds, Predicate<AgentRunLease> claimed) {
        return lease(sandbox, kinds, () -> {}, claimed);
    }

    /**
     * The domain fence precedes the sandbox, run and domain row locks. A claim that holds its run retires the sandbox:
     * the lease revokes it, and deletes its claim after the commit, so its slot is free before the reaper's next tick.
     */
    public Optional<AgentRunLease> lease(
            LiveSandbox sandbox, Set<AgentRunKind> kinds, Runnable beforeWrite, Predicate<AgentRunLease> claimed) {
        return lease(sandbox, kinds, null, beforeWrite, claimed);
    }

    /** A gateway pull must still have time for its reply when the claim commits. */
    public Optional<AgentRunLease> lease(
            LiveSandbox sandbox,
            Set<AgentRunKind> kinds,
            @Nullable LongSupplier remainingNanos,
            Runnable beforeWrite,
            Predicate<AgentRunLease> claimed) {
        if (kinds.isEmpty()) return Optional.empty();
        var result = Objects.requireNonNull(transactions.execute(status -> {
            if (remainingNanos != null) {
                long millis = TimeUnit.NANOSECONDS.toMillis(remainingNanos.getAsLong());
                if (millis <= 0) return Claim.EMPTY;
                sandboxes.limitClaimTransaction(millis);
            }
            Claim claim = leaseLocked(sandbox, kinds, beforeWrite, claimed);
            if (remainingNanos != null && remainingNanos.getAsLong() <= 0) {
                status.setRollbackOnly();
                return Claim.EMPTY;
            }
            return claim;
        }));
        if (result.retired()) deleteRevoked(sandbox);
        return Optional.ofNullable(result.lease());
    }

    /** Whether the sandbox still serves: a revoked or deleted one answers no more runs. */
    public boolean isLive(LiveSandbox sandbox) {
        return sandboxes
                .findLive(sandbox.workspaceId(), sandbox.subjectKey())
                .filter(row -> row.getId().equals(sandbox.id()))
                .isPresent();
    }

    private record Claim(@Nullable AgentRunLease lease, boolean retired) {
        private static final Claim EMPTY = new Claim(null, false);
    }

    private Claim leaseLocked(
            LiveSandbox sandbox, Set<AgentRunKind> kinds, Runnable beforeWrite, Predicate<AgentRunLease> claimed) {
        beforeWrite.run();
        if (sandboxes
                .tryLockForClaim(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                .isEmpty()) return Claim.EMPTY;
        // Checked before any run is claimed: if the revocation fails, the claim rolls back and no run starts here. The
        // run's end retires such a sandbox already (SourceCarrierSandboxes); this is the guard for any run that did not
        // end, such as one whose lease was lost.
        if (sandboxes.carriesSource(sandbox.id(), sandbox.workspaceId())) {
            revoke(sandbox, Revocation.CARRIES_SOURCE);
            return new Claim(null, true);
        }
        var lease = runs.claimSubject(sandbox.workspaceId(), sandbox.subjectKey(), kinds);
        if (lease.isEmpty()) return Claim.EMPTY;
        var leased = lease.get();
        var previous = MDC.getCopyOfContextMap();
        try {
            MDC.put(StructuredLogKeys.SANDBOX_NAME, sandbox.claimName());
            MDC.put(StructuredLogKeys.SUBJECT_KEY, sandbox.subjectKey());
            MDC.put(StructuredLogKeys.WORKSPACE_ID, Long.toString(sandbox.workspaceId()));
            MDC.put(StructuredLogKeys.RUN_ID, leased.runId().toString());
            MDC.put(StructuredLogKeys.RUN_EPOCH, Integer.toString(leased.epoch()));
            MDC.remove(StructuredLogKeys.JOB_ID);
            MDC.remove(StructuredLogKeys.JOB_ATTEMPT);
            String reviewId = sandbox.reviewId();
            if (reviewId == null) MDC.remove(StructuredLogKeys.REVIEW_ID);
            else MDC.put(StructuredLogKeys.REVIEW_ID, reviewId);
            if (!claimed.test(leased)) {
                if (runs.isHeld(new AgentRunRef(leased.runId(), sandbox.workspaceId()))) {
                    revoke(sandbox, Revocation.RUN_HELD);
                    return new Claim(null, true);
                }
                return Claim.EMPTY;
            }
            sandboxes.used(sandbox.id(), sandbox.workspaceId());
            // A composition's first claim binds the deadline after the claim read the lease, and the driver times the
            // run from the deadline that it receives. A turn's deadline is on the conversation clock,
            // which the driver does not read, so its lease stays as it was read.
            Instant written = leased.kind() == AgentRunKind.TURN
                    ? null
                    : runs.find(new AgentRunRef(leased.runId(), sandbox.workspaceId()))
                            .map(AgentRun::getDeadline)
                            .orElse(null);
            var answered = written == null || written.equals(leased.deadline())
                    ? leased
                    : new AgentRunLease(
                            leased.runId(),
                            leased.workspaceId(),
                            leased.kind(),
                            leased.concurrencyKey(),
                            leased.attempt(),
                            leased.epoch(),
                            leased.leasedAt(),
                            leased.leasedUntil(),
                            written);
            TransactionCallbacks.afterCommit(() -> log.atInfo()
                    .addKeyValue("event.name", "agent.sandbox.leased")
                    .addKeyValue(StructuredLogKeys.SANDBOX_NAME, sandbox.claimName())
                    .addKeyValue(StructuredLogKeys.SUBJECT_KEY, sandbox.subjectKey())
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, sandbox.workspaceId())
                    .addKeyValue(StructuredLogKeys.RUN_ID, leased.runId())
                    .addKeyValue(StructuredLogKeys.RUN_EPOCH, leased.epoch())
                    .log("Sandbox leased its subject's next run"));
            return new Claim(answered, false);
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    /** Frees one physical conversation slot for queued work, oldest idle first; failed deletion stays owned. */
    public boolean releaseIdleConversation() {
        var row = Objects.requireNonNull(transactions.execute(status -> sandboxes.retireIdleConversation()));
        if (row.isEmpty()) return false;
        meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "idle").increment();
        SandboxEvents.event(log.atInfo(), "agent.sandbox.taken_back", row.get())
                .addKeyValue("sandbox.reason", "idle")
                .log("Idle conversation sandbox retired to make room for queued work");
        deleteClaim(row.get());
        return true;
    }

    /**
     * Takes back the subject's sandbox now, as an erasure or a change of access to the subject does. Its token stops
     * at once; its claim goes now, or at the reaper's next tick if the API refuses.
     */
    public void release(long workspaceId, String subjectKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is released outside a transaction, before its claim is deleted");
        Objects.requireNonNull(transactions.execute(status -> sandboxes.release(workspaceId, subjectKey)))
                .ifPresent(this::deleteClaim);
    }

    /** Deletes the physical sandbox named by a copy receipt; a newer sandbox of the subject stays. */
    public void release(long workspaceId, UUID sandboxId) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is released outside a transaction, before its claim is deleted");
        var row = Objects.requireNonNull(transactions.execute(status -> sandboxes.releaseCopy(sandboxId, workspaceId)));
        if (row.isPresent()) {
            deleteClaim(row.get());
        } else {
            if (sandboxes.existsById(sandboxId))
                throw new IllegalArgumentException("The sandbox does not belong to the copy's workspace");
            // Workspace purge removes the row first. The copy receipt still names its physical sandbox.
            claims.delete(claimName(sandboxId));
        }
    }

    /**
     * Takes a sandbox back in the caller's transaction: its token stops when the transaction commits, and the reaper
     * deletes its claim at its next tick. Nothing here calls the API, so the transaction holds no network call.
     */
    public void revoke(LiveSandbox sandbox, Revocation reason) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is revoked in the transaction of the change that revokes it");
        sandboxes
                .releaseSandbox(sandbox.id(), sandbox.workspaceId())
                .ifPresent(row -> TransactionCallbacks.afterCommit(() -> {
                    meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", reason.value())
                            .increment();
                    SandboxEvents.event(
                                    reason == Revocation.UNISOLATED ? log.atWarn() : log.atInfo(),
                                    "agent.sandbox.taken_back",
                                    row)
                            .addKeyValue("sandbox.reason", reason.value())
                            .log("Sandbox revoked; its claim is deleted next");
                }));
    }

    /** Takes back a sandbox after it served the source of a run. */
    public void revokeSourceCarrier(LiveSandbox sandbox) {
        revoke(sandbox, Revocation.CARRIES_SOURCE);
    }

    /** Frees a revoked sandbox's slot after commit. The reaper retries any deletion the claim API fails. */
    public void deleteRevoked(LiveSandbox sandbox) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox claim is deleted after its revocation commits");
        try {
            sandboxes.findDeleting(sandbox.id(), sandbox.workspaceId()).ifPresent(this::deleteClaim);
        } catch (RuntimeException e) {
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.delete_failed")
                    .addKeyValue(StructuredLogKeys.SANDBOX_NAME, sandbox.claimName())
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Sandbox claim deletion failed; the reaper retries it");
        }
    }

    /** Deletes a {@code DELETING} sandbox's claim, then its row, and reads how it ended before its Pod goes. */
    void deleteClaim(AgentSandboxRepository.SandboxRow row) {
        deleteClaim(row, readEnd(row));
    }

    /**
     * Deletes the claim, then the row. A failure leaves both for the reaper's next tick. Several replicas can delete
     * the same row at once, and a later tick repeats a failed one, so only the call whose statement deletes the row
     * records the end and reports the free slot: once for each sandbox, after nothing of the deletion is left to fail.
     *
     * @param end how the sandbox ended, read before its claim goes
     */
    void deleteClaim(AgentSandboxRepository.SandboxRow row, SandboxEnd end) {
        // Read while the row still holds the sandbox's lifetime.
        UUID run = servedRun(row);
        claims.delete(row.getClaimName());
        Integer gone = transactions.execute(status -> sandboxes.deleteGone(row.getId(), row.getWorkspaceId()));
        if (gone != null && gone == 1) {
            recordEnd(row, end, run);
            freed.forEach(Runnable::run);
        }
    }

    /** A read that fails never stops the deletion. */
    private SandboxEnd readEnd(AgentSandboxRepository.SandboxRow row) {
        try {
            return claims.podEnd(row.getClaimName()).map(SandboxEnd::of).orElseGet(SandboxEnd::deleted);
        } catch (RuntimeException e) {
            return SandboxEnd.unread(e);
        }
    }

    /** One record and one count for each ended sandbox. The record holds no output of the sandbox. */
    private void recordEnd(AgentSandboxRepository.SandboxRow row, SandboxEnd end, @Nullable UUID run) {
        meters.counter(
                        AgentMetrics.AGENT_SANDBOX_ENDED,
                        "kind",
                        AgentSandboxKind.valueOf(row.getKind()).value(),
                        "reason",
                        end.reason().value())
                .increment();
        var event = SandboxEvents.event(log.atInfo(), "agent.sandbox.ended", row)
                .addKeyValue("sandbox.reason", end.reason().value())
                .addKeyValue("sandbox.oom", end.oom());
        if (run != null) event = event.addKeyValue(StructuredLogKeys.RUN_ID, run);
        if (end.exitCode() != null) event = event.addKeyValue("sandbox.exit_code", end.exitCode());
        if (end.terminationReason() != null)
            event = event.addKeyValue("sandbox.termination_reason", end.terminationReason());
        if (end.restartCount() != null) event = event.addKeyValue("sandbox.restart_count", end.restartCount());
        if (end.errorType() != null) event = event.addKeyValue("error.type", end.errorType());
        if (end.httpStatus() != null) event = event.addKeyValue("http.response.status_code", end.httpStatus());
        event.log("Sandbox ended");
    }

    /** The record names the sandbox's latest run when it can; a failed read leaves it out and keeps the deletion going. */
    private @Nullable UUID servedRun(AgentSandboxRepository.SandboxRow row) {
        try {
            return sandboxes.findServedRunId(row.getId(), row.getWorkspaceId()).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A sandbox's claim name, which is also its Sandbox's and its Pod's. */
    static String claimName(UUID sandboxId) {
        return "agent-" + sandboxId;
    }

    /** The gateway URL with its host as an address: the sandbox network policy allows no DNS. */
    private String gatewayAddress() {
        if (gatewayUrl.isEmpty())
            throw new IllegalStateException("A sandbox claim needs hephaestus.agent.sandbox.gateway-url");
        URI url = URI.create(gatewayUrl);
        String address = resolve.apply(url.getHost());
        String host = address.contains(":") ? "[" + address + "]" : address;
        return url.getScheme() + "://" + host + (url.getPort() < 0 ? "" : ":" + url.getPort());
    }

    private static LiveSandbox live(AgentSandboxRepository.SandboxRow row) {
        return new LiveSandbox(
                row.getId(), row.getWorkspaceId(), row.getSubjectKey(), AgentSandboxKind.valueOf(row.getKind()));
    }

    private record Requested(AgentSandboxRepository.SandboxRow row, boolean created) {}
}
