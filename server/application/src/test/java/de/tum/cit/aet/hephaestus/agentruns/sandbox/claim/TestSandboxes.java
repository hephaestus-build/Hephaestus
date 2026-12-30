package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates database rows and credentials for gateway tests without a cluster. */
public final class TestSandboxes extends AgentSandboxes {
    /** The sandbox's credential, which the gateway takes ({@link AttemptTokenIssuer#issueForSandbox}). */
    static final String TOKEN_ENV = "HEPHAESTUS_SANDBOX_TOKEN";

    static final String GATEWAY_ENV = "HEPHAESTUS_GATEWAY_URL";

    /** Keeps a dispatched sandbox's shutdown inside its token's longest life while the request reaches the server. */
    private static final Duration SHUTDOWN_MARGIN = Duration.ofMinutes(1);

    private final AgentSandboxRepository sandboxes;
    private final WorkspaceLocks workspaces;
    private final SandboxClaims claims;
    private final AttemptTokenIssuer tokens;
    private final TransactionTemplate transactions;
    private final String gatewayUrl;

    TestSandboxes(
            AgentSandboxRepository sandboxes,
            WorkspaceLocks workspaces,
            AgentRuns runs,
            SandboxClaims claims,
            AttemptTokenIssuer tokens,
            TransactionTemplate transactions,
            String gatewayUrl,
            MeterRegistry meters) {
        super(sandboxes, runs, transactions, meters);
        this.sandboxes = sandboxes;
        this.workspaces = workspaces;
        this.claims = claims;
        this.tokens = tokens;
        this.transactions = transactions;
        this.gatewayUrl = gatewayUrl;
    }

    /** The workspace is not active, so it gets no sandbox: it is suspended, purged, or being erased. */
    public static final class InactiveWorkspaceException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        InactiveWorkspaceException(long workspaceId) {
            super("Workspace " + workspaceId + " is not active and gets no sandbox");
        }
    }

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
                                gatewayUrl)));
            } catch (RuntimeException e) {
                // This sandbox only: the reaper may have taken it back already, and a newer one of the subject stays.
                try {
                    transactions.executeWithoutResult(status -> sandboxes.releaseSandbox(row.getId(), workspaceId));
                } catch (RuntimeException release) {
                    e.addSuppressed(release);
                }
                throw e;
            }
            boolean live = Objects.requireNonNull(
                            transactions.execute(status -> sandboxes.findLive(workspaceId, subjectKey)))
                    .filter(current -> current.getId().equals(row.getId()))
                    .isPresent();
            if (!live) {
                claims.delete(row.getClaimName());
                throw new IllegalStateException("The sandbox was taken back as its claim was created");
            }
        }
        return live(row);
    }

    public LiveSandbox ensure(long workspaceId, String subjectKey, AgentSandboxKind kind) {
        return ensure(
                workspaceId,
                subjectKey,
                kind,
                Instant.now().plus(tokens.longestSandboxToken()).minus(SHUTDOWN_MARGIN));
    }

    /** Physical slots of this kind in every workspace, including sandboxes awaiting deletion. */
    public int live(AgentSandboxKind kind) {
        return sandboxes.countLive(kind.name());
    }

    @Override
    void deleteRow(AgentSandboxRepository.SandboxRow row) {
        claims.delete(row.getClaimName());
        super.deleteRow(row);
    }

    @Override
    public void release(long workspaceId, UUID sandboxId) {
        boolean purged = !sandboxes.existsById(sandboxId);
        super.release(workspaceId, sandboxId);
        if (purged) claims.delete(claimName(sandboxId));
    }

    private static LiveSandbox live(AgentSandboxRepository.SandboxRow row) {
        return new LiveSandbox(
                row.getId(), row.getWorkspaceId(), row.getSubjectKey(), AgentSandboxKind.valueOf(row.getKind()));
    }

    private record Requested(AgentSandboxRepository.SandboxRow row, boolean created) {}
}
