package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/**
 * In-process signal that a Connection crossed the ACTIVE boundary, published from the single
 * transition funnel ({@code ConnectionLifecycle}) inside the transition's transaction.
 * Vendor adapters react with {@code @TransactionalEventListener(AFTER_COMMIT)} to run
 * connect-time work (webhook registration, an initial sync) the moment an admin connects,
 * instead of waiting for the next scheduler tick. Published only on a genuine state change —
 * same-state no-ops and idempotent audit replays stay silent. Only
 * {@link SuspensionReported} says what the provider reported, also without a change.
 */
@NamedInterface(name = "connection", propagate = false)
public sealed interface ConnectionLifecycleEvent {
    long connectionId();

    long workspaceId();

    IntegrationKind kind();

    /** The Connection just became ACTIVE (fresh connect or reactivation). */
    @NamedInterface(name = "connection", propagate = false)
    record Activated(long connectionId, long workspaceId, IntegrationKind kind) implements ConnectionLifecycleEvent {}

    /** The Connection just left ACTIVE: it was uninstalled. */
    @NamedInterface(name = "connection", propagate = false)
    record Deactivated(long connectionId, long workspaceId, IntegrationKind kind) implements ConnectionLifecycleEvent {}

    /**
     * The provider reported that the access is gone on its side, and that ended the Connection. {@link Deactivated}
     * follows. A listener that changes the workspace joins this transaction: after it, the same account can connect
     * again, and a late change would undo that.
     */
    @NamedInterface(name = "connection", propagate = false)
    record RemovedAtProvider(long connectionId, long workspaceId, IntegrationKind kind)
            implements ConnectionLifecycleEvent {}

    /**
     * The provider said whether it suspends the access of an active Connection. Published for each report, also when
     * nothing changed, so a workspace that disagrees with the provider follows the next report.
     */
    @NamedInterface(name = "connection", propagate = false)
    record SuspensionReported(long connectionId, long workspaceId, IntegrationKind kind, boolean suspended)
            implements ConnectionLifecycleEvent {}

    /**
     * The Connection ended and its data waits for its erasure. Whatever must not outlive the connection ends in this
     * transaction.
     */
    @NamedInterface(name = "connection", propagate = false)
    record Removed(long connectionId, long workspaceId, IntegrationKind kind) implements ConnectionLifecycleEvent {}
}
