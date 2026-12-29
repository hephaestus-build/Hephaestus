package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The repositories that a workspace stopped on a provider's server. A stop outlives the repository's monitor and its
 * mirror, and the connection to the server.
 *
 * <p>Each change joins the caller's transaction. The caller holds the row of the active connection first, so that a
 * stop, an add, a discovery and a removal of kept work wait for each other.
 */
public interface StoppedRepositories {
    /** Empty when nothing is stopped on the server. The text of {@code serverUrl} must be the registered one. */
    List<Stop> stopped(long workspaceId, long connectionId, IdentityProviderType type, String serverUrl);

    /**
     * Stops the repository under a new receipt, which replaces an earlier one. Without a receipt the repository stays
     * stopped, and no kept work of it can be removed.
     */
    void stop(
            long workspaceId,
            long connectionId,
            IdentityProviderType type,
            String serverUrl,
            long nativeId,
            @Nullable UUID receipt);

    /** Ends the stop and its receipt. */
    void include(long workspaceId, long connectionId, IdentityProviderType type, String serverUrl, long nativeId);

    /** The receipt is what a removal of the repository's kept work must name. */
    record Stop(long nativeId, @Nullable UUID receipt) {}
}
