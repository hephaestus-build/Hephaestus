package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/**
 * Erases the rows that one module owns when a connection ends. Each module implements it once for its own rows, not
 * once per provider. Connections calls every implementation that covers the kind, in one transaction with the end of
 * the connection: first each {@link #hold}, then it takes the workspace's context fence, then each {@link #erase} in
 * the order of {@link Rows}. A failure rolls back all of them, and the connection stays.
 *
 * <p>The server does not start when a provider that it can connect has no implementation for one of the {@link Rows}.
 *
 * <p>Both methods join the caller's transaction and are idempotent. The two steps and their order are in {@code
 * docs/contributor/transactions.mdx} § Lock in one order.
 */
@NamedInterface(name = "spi", propagate = false)
public interface ConnectionDataErasure {

    /** Whose rows an implementation erases, in the order in which Connections erases them. */
    @NamedInterface(name = "spi", propagate = false)
    enum Rows {
        /** What Hephaestus derived from the provider's data: the practice results and their feedback. */
        DERIVED,
        /** What Hephaestus stored from the provider: the mirrored work, documents or messages. */
        SOURCE
    }

    boolean covers(IntegrationKind kind);

    Rows rows();

    /**
     * Locks the rows that the lock order puts before the context fence, because another writer holds one of them while
     * it waits for the fence. An owner without such rows keeps this default.
     */
    default void hold(WorkspaceConnectionRef ref) {}

    /** What {@link #erase} erases for a connection of this kind, as the person reads it who confirms the disconnect. */
    Set<Erased> erases(IntegrationKind kind);

    /** What that person could expect to lose here and does not. */
    Set<Kept> keeps(IntegrationKind kind);

    /** Erases the rows. Connections holds the workspace's context fence exclusively. */
    void erase(WorkspaceConnectionRef ref);
}
