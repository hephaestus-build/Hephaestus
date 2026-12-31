package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The repositories that a workspace stopped on a provider's server. A stop outlives the repository's monitor and its
 * mirror, and the connection to the server.
 */
public interface StoppedRepositories {
    /** Empty when nothing is stopped on the server. The text of {@code serverUrl} must be the registered one. */
    List<Stop> stopped(long workspaceId, long connectionId, IdentityProviderType type, String serverUrl);

    /** The receipt is what a removal of the repository's kept work must name. */
    record Stop(long nativeId, @Nullable UUID receipt) {}
}
