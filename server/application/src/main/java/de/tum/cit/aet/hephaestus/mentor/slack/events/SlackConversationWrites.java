package de.tum.cit.aet.hephaestus.mentor.slack.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The connection that a developer's Slack DM arrived on, and the writes that hold it. A disconnect either commits
 * first, and nothing is stored, or waits and then erases what the write stored.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackConversationWrites {

    private final SlackStoredConnections slackStoredConnections;
    private final ConnectionQueries connections;
    private final ConnectionLocks locks;
    private final TransactionTemplate transactions;

    SlackConversationWrites(
            SlackStoredConnections slackStoredConnections,
            ConnectionQueries connections,
            ConnectionLocks locks,
            TransactionTemplate transactions) {
        this.slackStoredConnections = slackStoredConnections;
        this.connections = connections;
        this.locks = locks;
        this.transactions = transactions;
    }

    /** The workspace of a Slack team, with its connection as it was when the message arrived here. */
    record Source(long workspaceId, ConnectionFencingToken connection) {}

    Optional<Source> source(String teamId) {
        return slackStoredConnections
                .resolveWorkspaceId(teamId)
                .flatMap(workspaceId -> slackStoredConnections
                        .findGrant(workspaceId, teamId)
                        .map(grant -> new Source(workspaceId, grant)));
    }

    /** What a developer wrote before the current connection gets no answer, also when it is handled only now. */
    boolean predatesConnection(long workspaceId, String ts) {
        return connections
                .activeSince(workspaceId, IntegrationKind.SLACK)
                .filter(activated -> EarlierConnection.owns(ts, activated))
                .isPresent();
    }

    /** A change that Slack sent before the app was removed still applies while the removed app's data is stored. */
    Optional<Long> storedWorkspace(String teamId) {
        return slackStoredConnections
                .resolveWorkspaceId(teamId)
                .or(() -> slackStoredConnections.resolveRemovedWorkspaceId(teamId));
    }

    /**
     * Holds the connection for {@code work}, in one transaction. After a disconnect, a reconnect or a new token, the
     * inbox delivers the message again and it starts with the connection of then.
     *
     * @return what {@code work} answered
     */
    boolean write(Source source, BooleanSupplier work) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (!locks.share(source.workspaceId(), source.connection()))
                throw new ConnectionEndedException(source.workspaceId());
            return work.getAsBoolean();
        }));
    }

    /** Runs {@code work}, which changes stored data only, unless the team's data is gone. */
    void changeStored(long workspaceId, String teamId, Runnable work) {
        transactions.executeWithoutResult(status -> {
            if (locks.shareStored(workspaceId, IntegrationKind.SLACK, teamId)) work.run();
        });
    }
}
