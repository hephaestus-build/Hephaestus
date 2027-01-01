package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores what a provider answered only while the connection that authorized the read is still the workspace's connection.
 * Call {@link #begin} before the credential of the read is taken, and {@link #write} once for each answer.
 */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class SourceWrites implements SyncRunWriteCheck {
    /** How often a write that another transaction blocks is tried again. Use it only outside a transaction. */
    public static final RetryPolicy CONTENTION = RetryPolicy.builder()
            .includes(PessimisticLockingFailureException.class)
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .jitter(Duration.ofMillis(50))
            .multiplier(2)
            .maxDelay(Duration.ofSeconds(1))
            .build();

    private final ActiveConnections sources;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionLocks locks;
    private final WorkspaceLocks workspaceLocks;
    private final TransactionTemplate transactions;
    private final SyncRunFence fence;
    private final OwnerScope owners;
    private final RetryTemplate retries = new RetryTemplate(CONTENTION);

    /** The connection of one workspace that authorizes one read. */
    public record SourceGrant(long workspaceId, ConnectionFencingToken connection) {}

    /**
     * As {@link #find}, for a read that needs the connection.
     *
     * @throws ConnectionEndedException when the workspace has no active connection of the kind
     */
    public SourceGrant begin(long workspaceId, IntegrationKind kind) {
        return find(workspaceId, kind).orElseThrow(() -> new ConnectionEndedException(workspaceId));
    }

    /**
     * The grant of the workspace's connection as it is now. A credential taken after this call can be newer than the
     * grant, never older, so an answer of an ended credential is never stored. Empty when the workspace is not active or
     * has no active connection of the kind.
     */
    public Optional<SourceGrant> find(long workspaceId, IntegrationKind kind) {
        return grant(workspaceId, ScmReadTarget.active(sources, workspaceId, kind));
    }

    public Optional<SourceGrant> find(long workspaceId, IntegrationKind kind, long connectionId) {
        WorkReadTarget.requireTarget(workspaceId, connectionId);
        return grant(
                workspaceId,
                sources.findActive(workspaceId, connectionId).filter(source -> kind.equals(source.kind())));
    }

    private Optional<SourceGrant> grant(long workspaceId, Optional<ActiveConnection> active) {
        return active.filter(source -> workspaces
                        .findState(workspaceId)
                        .filter(WorkspaceState::active)
                        .isPresent())
                .map(ActiveConnection::fencingToken)
                .map(grant -> {
                    SyncRunFence.requireSource(workspaceId, grant);
                    return new SourceGrant(workspaceId, grant);
                });
    }

    /**
     * The grant for one page of a longer read. Take it before the page is asked for, and write the page with it: a token
     * that was renewed since {@code start} then authorizes both. What the whole read proves, such as a deletion, is written
     * with {@code start}. So a read during which the token was renewed proves nothing, and the next run repeats it.
     *
     * @throws ConnectionEndedException after a disconnect or a reconnect
     */
    public SourceGrant renewed(SourceGrant start) {
        var began = start.connection();
        return find(start.workspaceId(), began.kind(), began.connectionId())
                .filter(now -> now.connection().connectionId() == began.connectionId()
                        && now.connection().lifecycleGeneration() == began.lifecycleGeneration())
                .orElseThrow(() -> new ConnectionEndedException(start.workspaceId()));
    }

    /**
     * Runs one step of a longer sync, and once more when the token of the connection was replaced while it ran. The answers
     * to the old token are not stored, so the step asks again with the new one. It must be a step that can run again.
     *
     * @throws ConnectionEndedException after a disconnect or a reconnect, or when the token is replaced a second time
     */
    public <T extends @Nullable Object> T againAfterRenewal(long workspaceId, IntegrationKind kind, Supplier<T> step) {
        var start = begin(workspaceId, kind);
        try {
            return step.get();
        } catch (ConnectionEndedException ended) {
            if (renewed(start).equals(start)) throw ended;
        }
        return step.get();
    }

    /**
     * Runs the write in one transaction that a disconnect, a new credential and a purge of the workspace wait for.
     * Writes of one connection do not wait for each other. The write must not lock or update the row of the workspace or
     * of the connection: two writes that share a row would then wait for each other.
     *
     * @throws ConnectionEndedException when the grant ended; nothing is written
     */
    public <T extends @Nullable Object> T write(SourceGrant grant, Supplier<T> write) {
        SyncRunFence.requireSource(grant.workspaceId(), grant.connection());
        return transactions.execute(status -> {
            if (!locks.share(grant.workspaceId(), grant.connection())) {
                throw new ConnectionEndedException(grant.workspaceId());
            }
            fence.check();
            if (IntegrationKind.GITLAB.equals(grant.connection().kind())) owners.keepWorkspaceJob(grant.workspaceId());
            return write.get();
        });
    }

    /**
     * A change of connection settings takes the connection for update after it has locked the provider resources.
     * Sharing it first would invert that order. Check the grant and the job before the transaction can commit.
     * The change must keep the server address because a move would take the copy fence after the workspace lock.
     */
    public void writeSettings(SourceGrant grant, Runnable change) {
        SyncRunFence.requireSource(grant.workspaceId(), grant.connection());
        transactions.executeWithoutResult(status -> {
            if (!workspaceLocks.holdActive(grant.workspaceId()))
                throw new ConnectionEndedException(grant.workspaceId());
            change.run();
            if (!locks.share(grant.workspaceId(), grant.connection()))
                throw new ConnectionEndedException(grant.workspaceId());
            fence.check();
        });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void checkWithConnection() {
        checkActiveRun();
    }

    private void checkActiveRun() {
        var connection = fence.heldConnection();
        if (connection.isEmpty()) return;
        var held = connection.get();
        if (!workspaceLocks.holdActive(held.workspaceId())
                || !locks.shareActive(held.workspaceId(), held.connectionId())) {
            throw new ConnectionEndedException(held.workspaceId());
        }
        fence.check();
    }

    /** A write from stored data, without a provider answer. A sync must still own its job and connection. */
    public <T extends @Nullable Object> T writeLocal(Supplier<T> write) {
        return transactions.execute(status -> {
            checkActiveRun();
            return write.get();
        });
    }

    /**
     * As {@link #write}, for a write that another transaction can block for a moment, such as the login of a person. Each
     * attempt has its own transaction and checks the connection again, so nothing is locked during the wait. Call it
     * outside a transaction, with a write that can run again.
     */
    public <T extends @Nullable Object> T writeWithRetry(SourceGrant grant, Supplier<T> write) {
        return retries.invoke(() -> write(grant, write));
    }
}
