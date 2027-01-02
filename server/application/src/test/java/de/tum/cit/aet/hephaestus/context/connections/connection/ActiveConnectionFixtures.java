package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.ToolFacts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Source connections as {@link ActiveConnections} and {@link RecordedConnections} return them. */
public final class ActiveConnectionFixtures {
    private static final Instant SINCE = Instant.parse("2026-03-01T00:00:00Z");

    private ActiveConnectionFixtures() {}

    public static ActiveConnection gitHubApp(
            long id, @Nullable Long installationId, ConnectionProblemType... problems) {
        return source(
                new ConnectionFencingToken(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.INSTALLATION_APP,
                "https://github.com",
                installationId == null ? null : installationId.toString(),
                installationId == null ? null : new InstallationFacts(installationId),
                problems);
    }

    public static ActiveConnection gitHubToken(long id, String serverUrl) {
        return source(
                new ConnectionFencingToken(id, IntegrationKind.GITHUB, 0L, 0L),
                AuthMode.ACCESS_TOKEN,
                serverUrl,
                "pat",
                null);
    }

    public static ActiveConnection gitLab(long id, long groupId, String serverUrl, ConnectionProblemType... problems) {
        return source(
                new ConnectionFencingToken(id, IntegrationKind.GITLAB, 0L, 0L),
                AuthMode.ACCESS_TOKEN,
                serverUrl,
                serverUrl,
                new GroupFacts(groupId),
                problems);
    }

    /** A token connection of either provider. */
    public static ActiveConnection token(IntegrationKind kind, long id, String serverUrl) {
        return IntegrationKind.GITLAB.equals(kind) ? gitLab(id, 41L, serverUrl) : gitHubToken(id, serverUrl);
    }

    public static ActiveConnection withAccountId(ActiveConnection source, long accountId) {
        return new ActiveConnection(
                source.fencingToken(),
                source.version(),
                source.authMode(),
                source.server(),
                source.providerAccountId(),
                accountId,
                source.accountPath(),
                source.since(),
                source.problems(),
                source.pausedByAdmin(),
                source.facts(),
                source.serverId(),
                source.setsRoles());
    }

    public static ActiveConnection withAccountPath(ActiveConnection source, String path) {
        return new ActiveConnection(
                source.fencingToken(),
                source.version(),
                source.authMode(),
                source.server(),
                source.providerAccountId(),
                source.accountId(),
                path,
                source.since(),
                source.problems(),
                source.pausedByAdmin(),
                source.facts(),
                source.serverId(),
                source.setsRoles());
    }

    public static ActiveConnection withGrant(ActiveConnection source, ConnectionFencingToken fencingToken) {
        return new ActiveConnection(
                fencingToken,
                source.version(),
                source.authMode(),
                source.server(),
                source.providerAccountId(),
                source.accountId(),
                source.accountPath(),
                source.since(),
                source.problems(),
                source.pausedByAdmin(),
                source.facts(),
                source.serverId(),
                source.setsRoles());
    }

    public static ActiveConnection withProviderAccountId(ActiveConnection source, @Nullable String providerAccountId) {
        return new ActiveConnection(
                source.fencingToken(),
                source.version(),
                source.authMode(),
                source.server(),
                providerAccountId,
                source.accountId(),
                source.accountPath(),
                source.since(),
                source.problems(),
                source.pausedByAdmin(),
                source.facts(),
                source.serverId(),
                source.setsRoles());
    }

    /** What stays known of the connection in {@code state}. */
    public static RecordedConnection recorded(ActiveConnection source, ConnectionState state) {
        return new RecordedConnection(
                source.connectionId(),
                source.kind(),
                state,
                source.authMode(),
                source.server(),
                source.providerAccountId());
    }

    private static ActiveConnection source(
            ConnectionFencingToken fencingToken,
            AuthMode authMode,
            String serverUrl,
            @Nullable String providerAccountId,
            @Nullable ToolFacts facts,
            ConnectionProblemType... problems) {
        return new ActiveConnection(
                fencingToken,
                0L,
                authMode,
                ServerAddress.of(serverUrl),
                providerAccountId,
                null,
                null,
                SINCE,
                Set.of(problems),
                false,
                facts,
                7L,
                false);
    }
}
