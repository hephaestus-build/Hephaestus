package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The active GitHub or GitLab connection of a workspace, from one read of its row. It never holds a credential.
 *
 * @param fencingToken      the number of the connection. A write that follows a provider call checks it
 * @param version           changes with every change of the connection, also with one of its settings. A write compares
 *                          it with {@link LockedConnection#version} when the fencing token alone does not decide
 * @param authMode          how the requests of the workspace sign in
 * @param server         the server as the connection stores it
 * @param providerAccountId the account at the provider that the connection stands for
 * @param accountId         the native ID of the confirmed account, if known
 * @param accountPath       the confirmed login or group path, if known
 * @param since             when it last became active; null when no record names the time
 * @param problems          what is wrong with it now
 * @param pausedByAdmin     whether an admin holds it
 * @param serverId the registered server of this connection, absent before activation
 * @param facts             what only its tool has; null when it has nothing, as for a connection to GitHub with a token
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public record ActiveConnection(
        ConnectionFencingToken fencingToken,
        long version,
        AuthMode authMode,
        ServerAddress server,
        @Nullable String providerAccountId,
        @Nullable Long accountId,
        @Nullable String accountPath,
        @Nullable Instant since,
        Set<ConnectionProblemType> problems,
        boolean pausedByAdmin,
        @Nullable ToolFacts facts,
        @Nullable Long serverId,
        boolean setsRoles) {
    public long connectionId() {
        return fencingToken.connectionId();
    }

    public IntegrationKind kind() {
        return fencingToken.kind();
    }

    /** The web origin. It excludes any installation path. */
    public @Nullable String origin() {
        return ScmOrigin.of(server.value()).orElse(null);
    }

    public String serverUrl() {
        return server.value();
    }

    /** Whether the connection reads from the server at {@code url}. False when either names no comparable server. */
    public boolean isAt(@Nullable String url) {
        return server.matches(url);
    }

    public boolean has(ConnectionProblemType problem) {
        return problems.contains(problem);
    }

    /** Whether nothing may be read or written through it now: an admin holds it, or the provider suspends the access. */
    public boolean paused() {
        return pausedByAdmin || has(ConnectionProblemType.PROVIDER_SUSPENDED);
    }

    /** The facts that one tool has and the other does not. */
    @NamedInterface(name = "connection", propagate = false)
    public sealed interface ToolFacts {}

    /** @param installationId the installation of the App that the requests act for */
    @NamedInterface(name = "connection", propagate = false)
    public record InstallationFacts(long installationId) implements ToolFacts {
        /** Empty for a connection without an installation. */
        public static Optional<Long> installationOf(ActiveConnection connection) {
            return connection.facts() instanceof InstallationFacts(long installationId)
                    ? Optional.of(installationId)
                    : Optional.empty();
        }
    }

    /** @param groupId the native ID of the connected group */
    @NamedInterface(name = "connection", propagate = false)
    public record GroupFacts(long groupId) implements ToolFacts {
        /** Empty for a connection without a group. */
        public static Optional<Long> groupOf(ActiveConnection connection) {
            return connection.facts() instanceof GroupFacts(long groupId) ? Optional.of(groupId) : Optional.empty();
        }
    }
}
