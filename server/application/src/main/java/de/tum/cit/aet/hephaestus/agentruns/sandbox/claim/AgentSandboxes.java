package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@NamedInterface(name = "sandbox", propagate = false)
public class AgentSandboxes {

    private static final Logger log = LoggerFactory.getLogger(AgentSandboxes.class);

    private final AgentSandboxRepository sandboxes;
    private final AgentRuns runs;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;

    AgentSandboxes(
            AgentSandboxRepository sandboxes,
            AgentRuns runs,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        this.sandboxes = sandboxes;
        this.runs = runs;
        this.transactions = transactions;
        this.meters = meters;
        // Registered at start, so an alert on a count that is still zero has a series to read.
        for (Revocation reason : Revocation.values())
            meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", reason.value());
    }

    /** Why the server takes a live sandbox back before expiry. */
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
         * keep a slot that the dispatch needs, until cleanup.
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
     * sandbox, so cleanup cannot retire it between the check and the claim. {@code claimed} moves the run's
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
     * the lease revokes it, and deletes its row after the commit.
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

    public void release(long workspaceId, String subjectKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is released outside a transaction, before its row is deleted");
        Objects.requireNonNull(transactions.execute(status -> sandboxes.release(workspaceId, subjectKey)))
                .ifPresent(this::deleteRow);
    }

    /** Deletes the sandbox row named by a copy receipt; a newer sandbox of the subject stays. */
    public void release(long workspaceId, UUID sandboxId) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is released outside a transaction, before its row is deleted");
        var row = Objects.requireNonNull(transactions.execute(status -> sandboxes.releaseCopy(sandboxId, workspaceId)));
        if (row.isPresent()) {
            deleteRow(row.get());
        } else if (sandboxes.existsById(sandboxId)) {
            throw new IllegalArgumentException("The sandbox does not belong to the copy's workspace");
        }
    }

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
                            .log("Sandbox revoked; its row is deleted next");
                }));
    }

    /** Takes back a sandbox after it served the source of a run. */
    public void revokeSourceCarrier(LiveSandbox sandbox) {
        revoke(sandbox, Revocation.CARRIES_SOURCE);
    }

    /** Frees a revoked sandbox's slot after commit. The cleanup task retries failed deletions. */
    public void deleteRevoked(LiveSandbox sandbox) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox row is deleted after its revocation commits");
        try {
            sandboxes.findDeleting(sandbox.id(), sandbox.workspaceId()).ifPresent(this::deleteRow);
        } catch (RuntimeException e) {
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.delete_failed")
                    .addKeyValue(StructuredLogKeys.SANDBOX_NAME, sandbox.claimName())
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Could not delete the revoked sandbox row");
        }
    }

    void deleteRow(AgentSandboxRepository.SandboxRow row) {
        transactions.executeWithoutResult(status -> sandboxes.deleteGone(row.getId(), row.getWorkspaceId()));
    }

    /** A sandbox's claim name, which is also its Sandbox's and its Pod's. */
    static String claimName(UUID sandboxId) {
        return "agent-" + sandboxId;
    }

    private static LiveSandbox live(AgentSandboxRepository.SandboxRow row) {
        return new LiveSandbox(
                row.getId(), row.getWorkspaceId(), row.getSubjectKey(), AgentSandboxKind.valueOf(row.getKind()));
    }
}
