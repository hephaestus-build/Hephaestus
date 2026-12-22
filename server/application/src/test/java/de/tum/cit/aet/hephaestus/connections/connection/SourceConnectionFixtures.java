package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.AuthMode;
import de.tum.cit.aet.hephaestus.connections.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.SourceConnections;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import org.jspecify.annotations.Nullable;

/** Active source connections as {@link SourceConnections} returns them. */
public final class SourceConnectionFixtures {
    public static final Health HEALTHY = new Health(false, false);

    private SourceConnectionFixtures() {}

    public static SourceConnection gitHubApp(long id, @Nullable Long installationId) {
        return source(
                new ConnectionFencingToken(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.INSTALLATION_APP,
                "https://github.com",
                installationId,
                null,
                installationId == null ? null : installationId.toString(),
                new Health(false, false));
    }

    public static SourceConnection gitHubToken(long id, String serverUrl) {
        return source(
                new ConnectionFencingToken(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.ACCESS_TOKEN,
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
                new ConnectionFencingToken(id, IntegrationKind.GITLAB, 0L, 0L),
                AuthMode.ACCESS_TOKEN,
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

    public static SourceConnection withGrant(SourceConnection source, ConnectionFencingToken fencingToken) {
        return source(
                fencingToken,
                source.authMode(),
                source.serverUrl(),
                source.installationId(),
                source.groupId(),
                source.providerAccountId(),
                source.health());
    }

    public static SourceConnection withState(SourceConnection source, ConnectionState state) {
        return new SourceConnection(
                source.fencingToken(),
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
                source.fencingToken(),
                source.authMode(),
                source.serverUrl(),
                source.installationId(),
                source.groupId(),
                providerAccountId,
                source.health());
    }

    private static SourceConnection source(
            ConnectionFencingToken fencingToken,
            AuthMode authMode,
            String serverUrl,
            @Nullable Long installationId,
            @Nullable Long groupId,
            @Nullable String providerAccountId,
            Health health) {
        return new SourceConnection(
                fencingToken,
                ConnectionState.ACTIVE,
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
