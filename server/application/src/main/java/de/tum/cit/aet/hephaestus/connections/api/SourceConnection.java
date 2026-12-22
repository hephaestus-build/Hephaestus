package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import org.jspecify.annotations.Nullable;

/**
 * The GitHub or GitLab connection of a workspace, from one read of its row. It never holds a credential.
 *
 * @param version        changes with every change of the connection, also with one of its settings. A write compares it
 *                       with {@link HeldConnection#version} when the grant alone does not decide
 * @param serverUrl      the server as the connection stores it
 * @param origin         what {@code serverUrl} is compared by; null when it names no comparable server
 * @param installationId the installation of a GitHub App connection
 * @param groupId        the group of a GitLab connection
 */
@SourceControlContract
public record SourceConnection(
        ConnectionGrant grant,
        IntegrationState state,
        long version,
        AuthMode authMode,
        String serverUrl,
        @Nullable String origin,
        @Nullable Long installationId,
        @Nullable Long groupId,
        @Nullable String instanceKey,
        Health health) {
    public long connectionId() {
        return grant.connectionId();
    }

    public IntegrationKind kind() {
        return grant.kind();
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
     * @param webhookRegistered whether the provider sends events to this connection; null when Hephaestus cannot know
     * @param webhookFailed     the last registration of the webhook failed
     */
    public record Health(
            boolean credentialRefused,
            boolean providerSuspended,
            @Nullable Boolean webhookRegistered,
            boolean webhookFailed) {}
}
