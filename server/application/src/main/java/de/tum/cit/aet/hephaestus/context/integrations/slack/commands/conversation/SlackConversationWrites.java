package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackEventResources;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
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

    private final MessageTeams teams;
    private final MessageHistory history;
    private final ConnectionLocks locks;
    private final WorkspaceLocks workspaces;
    private final StoredEvents events;
    private final TransactionTemplate transactions;

    SlackConversationWrites(
            MessageTeams teams,
            MessageHistory history,
            ConnectionLocks locks,
            WorkspaceLocks workspaces,
            StoredEvents events,
            TransactionTemplate transactions) {
        this.events = events;
        this.teams = teams;
        this.history = history;
        this.locks = locks;
        this.workspaces = workspaces;
        this.transactions = transactions;
    }

    /** The workspace of a Slack team, with its connection as it was when the message arrived here. */
    record Source(
            long workspaceId,
            ConnectionFencingToken connection,
            @Nullable Instant since) {}

    Optional<Source> source(Receiver receiver, String teamId) {
        return teams.findActive(receiver.workspaceId())
                .filter(team -> team.connection().connectionId() == receiver.connectionId()
                        && team.teamId().equals(teamId))
                .map(team -> new Source(receiver.workspaceId(), team.connection(), team.since()));
    }

    boolean refusesToken(Source source) {
        return teams.findUse(source.workspaceId(), source.connection().connectionId())
                .tokenRefused();
    }

    /** A change sent before removal still applies while this installation's data is stored. */
    Optional<Long> storedWorkspace(Receiver receiver, String teamId) {
        return history.findStored(receiver.workspaceId()).stream()
                .filter(team -> team.connectionId() == receiver.connectionId()
                        && team.teamId().equals(teamId))
                .map(team -> team.workspaceId())
                .findFirst();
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

    /**
     * Ends the deliveries of a deleted message that still wait, such as for a working token, so none of them stores or
     * answers it later. A delivery that is handled at the same moment
     * either commits first or not at all.
     */
    void endWaiting(long workspaceId, String channelId, String ts, EventSteps attempt) {
        transactions.executeWithoutResult(status -> {
            // First the workspace, as a purge does. Otherwise each could wait for an event that the other holds.
            workspaces.holdForErasure(List.of(workspaceId));
            if (attempt.claim("slack.message.end-waiting"))
                events.endAbout(workspaceId, IntegrationKind.SLACK, null, SlackEventResources.source(channelId, ts));
        });
    }
}
