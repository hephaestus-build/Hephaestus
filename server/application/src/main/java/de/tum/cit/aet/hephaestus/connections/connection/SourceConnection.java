package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The GitHub or GitLab connection of a workspace, from one read of its row. It never holds a credential.
 *
 * @param version        changes with every change of the connection, also with one of its settings. A write compares it
 *                       with {@link LockedConnection#version} when the grant alone does not decide
 * @param serverUrl      the server as the connection stores it
 * @param origin         what {@code serverUrl} is compared by; null when it names no comparable server
 * @param installationId the installation of a GitHub App connection
 * @param groupId        the group of a GitLab connection
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public record SourceConnection(
        ConnectionFencingToken fencingToken,
        ConnectionState state,
        long version,
        AuthMode authMode,
        String serverUrl,
        @Nullable String origin,
        @Nullable Long installationId,
        @Nullable Long groupId,
        @Nullable String providerAccountId,
        Health health) {
    public long connectionId() {
        return fencingToken.connectionId();
    }

    public IntegrationKind kind() {
        return fencingToken.kind();
    }

    /** Whether the connection reads from the server at {@code url}. False when either names no comparable server. */
    public boolean isAt(@Nullable String url) {
        return origin != null && ScmOrigin.of(url).filter(origin::equals).isPresent();
    }

    /**
     * What Hephaestus last learned about the connection.
     *
     * @param credentialRefused the provider refused the stored credential
     * @param providerSuspended the provider paused the installation
     */
    @NamedInterface(name = "connection", propagate = false)
    public record Health(boolean credentialRefused, boolean providerSuspended) {}
}
