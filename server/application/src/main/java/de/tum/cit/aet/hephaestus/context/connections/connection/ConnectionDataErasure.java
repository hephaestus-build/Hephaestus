package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/**
 * Erases one owner's rows after a connection ends. Each call joins the transaction that Connections opens for that
 * owner. A retry starts with the first owner, so an owner must also succeed when its rows are already gone.
 *
 * <p>For a workspace purge or a restore, the caller owns the transaction. All owners must then take their source
 * locks before the first context fence (see the lock order in {@code docs/contributor/transactions.mdx}).
 */
@NamedInterface(name = "spi", propagate = false)
public interface ConnectionDataErasure {

    /**
     * Whose rows an implementation erases, in the order in which Connections erases them. Owners of the same rows go in
     * their {@code @Order}, as the lock order needs it when one transaction calls them all.
     */
    @NamedInterface(name = "spi", propagate = false)
    enum Rows {
        /** What Hephaestus derived from the provider's data: the practice results, their feedback and the answers. */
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

    /** Erases a batch under the exclusive context fence. Return {@link ErasureProgress#MORE} only after reducing the
     * number of rows left. Throw on failure so the transaction rolls back. */
    ErasureProgress erase(WorkspaceConnectionRef ref);

    /**
     * Repeats what {@link #erase} asked of a store outside this database, up to the time of that erasure. A restore can
     * bring back an older copy of such a store although the rows here are erased. An owner without one keeps this default.
     */
    default void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {}
}
