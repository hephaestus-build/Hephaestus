package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import org.jspecify.annotations.Nullable;

/** Active source connections as {@link SourceConnections} returns them. */
public final class SourceConnectionFixtures {
    public static final Health HEALTHY = new Health(false, false);

    private SourceConnectionFixtures() {}

    public static SourceConnection gitHubApp(long id, @Nullable Long installationId) {
        return source(
                new ConnectionGrant(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.INSTALLATION_APP,
                "https://github.com",
                installationId,
                null,
                installationId == null ? null : installationId.toString(),
                new Health(false, false));
    }

    public static SourceConnection gitHubToken(long id, String serverUrl) {
        return source(
                new ConnectionGrant(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.PERSONAL_ACCESS_TOKEN,
                serverUrl,
                null,
                null,
                "pat",
                HEALTHY);
    }

    public static SourceConnection gitLab(long id, long groupId, String serverUrl) {
        return gitLab(id, groupId, serverUrl, new Health(false, false));
    }

    public static SourceConnection gitLab(long id, long groupId, String serverUrl, Health health) {
        return source(
                new ConnectionGrant(id, IntegrationKind.GITLAB, 0L, 0L),
                AuthMode.PERSONAL_ACCESS_TOKEN,
                serverUrl,
                null,
                groupId,
                serverUrl,
                health);
    }

    /** A token connection of either provider. */
    public static SourceConnection token(IntegrationKind kind, long id, String serverUrl) {
        return kind == IntegrationKind.GITLAB ? gitLab(id, 41L, serverUrl) : gitHubToken(id, serverUrl);
    }

    public static SourceConnection withGrant(SourceConnection source, ConnectionGrant grant) {
        return source(
                grant,
                source.authMode(),
                source.serverUrl(),
                source.installationId(),
                source.groupId(),
                source.providerAccountId(),
                source.health());
    }

    public static SourceConnection withState(SourceConnection source, IntegrationState state) {
        return new SourceConnection(
                source.grant(),
                state,
                source.version(),
                source.authMode(),
                source.serverUrl(),
                source.origin(),
                source.installationId(),
                source.groupId(),
                source.providerAccountId(),
                source.health());
    }

    public static SourceConnection withProviderAccountId(SourceConnection source, @Nullable String providerAccountId) {
        return source(
                source.grant(),
                source.authMode(),
                source.serverUrl(),
                source.installationId(),
                source.groupId(),
                providerAccountId,
                source.health());
    }

    private static SourceConnection source(
            ConnectionGrant grant,
            AuthMode authMode,
            String serverUrl,
            @Nullable Long installationId,
            @Nullable Long groupId,
            @Nullable String providerAccountId,
            Health health) {
        return new SourceConnection(
                grant,
                IntegrationState.ACTIVE,
                0L,
                authMode,
                serverUrl,
                ScmOrigin.of(serverUrl).orElse(null),
                installationId,
                groupId,
                providerAccountId,
                health);
    }
}
