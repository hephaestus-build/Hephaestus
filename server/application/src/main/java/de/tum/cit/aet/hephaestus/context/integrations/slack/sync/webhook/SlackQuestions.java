package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackDirectChanges;
import de.tum.cit.aet.hephaestus.context.sync.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackQuestions {
    private final Integration<Void, Void, SlackMessageEvents.Delivery, SlackAccess.Scope> integration;
    private final EventRouter.Routing routing;
    private final ConnectionClients clients;
    private final TransactionTemplate transactions;
    private final SlackAccess access;
    private final SlackDirectChanges changes;

    public void forgetEdit(long workspace, String team, String channel, String stamp) {
        if (channel.matches("D[A-Z0-9]{1,31}") && SlackMessageEvents.validTimestamp(stamp))
            changes.changed(workspace, team, channel, stamp, SlackDirectChanges.Change.FORGET_EDIT);
    }

    public void direct(Event delivery, String team, JsonNode event, EventSteps steps) {
        Long workspace = delivery.workspaceId();
        Long connection = delivery.connectionId();
        if (workspace == null || connection == null) return;
        var channel = event.path("channel").asString("");
        if (!channel.matches("D[A-Z0-9]{1,31}")) return;
        if ("message_deleted".equals(event.path("subtype").asString(""))) {
            var stamp = event.path("deleted_ts").asString("");
            if (SlackMessageEvents.validTimestamp(stamp))
                changes.changed(workspace, team, channel, stamp, SlackDirectChanges.Change.DELETE);
            return;
        }
        if (SlackChannelEvents.isEdit(event) && SlackMessageEvents.validMessage(event))
            changes.changed(
                    workspace,
                    team,
                    channel,
                    event.path("message").path("ts").asString(""),
                    SlackDirectChanges.Change.EDIT);
        var principal = clients.open(new Receiver(workspace, connection)).principal();
        if (!principal.team().equals(team)) return;
        IntegrationEvents.deliver(
                integration,
                new SlackMessageEvents.Direct(event, principal.account()),
                delivery,
                steps,
                transactions,
                routing,
                clients::open);
    }

    /** A replay can reach this point after a newer edit, a deletion or a change of consent. */
    void channel(Event delivery, JsonNode envelope, EventSteps steps) {
        Long workspace = delivery.workspaceId();
        Long connection = delivery.connectionId();
        if (workspace == null || connection == null) return;
        var event = envelope.path("event");
        var channel = event.path("channel").asString("");
        boolean deletion = "message_deleted".equals(event.path("subtype").asString(""));
        var source = deletion ? event.path("previous_message") : SlackChannelEvents.message(event);
        String stamp = deletion
                ? event.path("deleted_ts").asString("")
                : source.path("ts").asString("");
        String root = source.path("thread_ts").asString(stamp);
        ConnectionClient client;
        try {
            client = clients.open(new Receiver(workspace, connection));
        } catch (SecurityException unavailable) {
            // The local tombstone is durable even when a suspended workspace cannot route a change.
            if (deletion) return;
            throw unavailable;
        }
        var principal = client.principal();
        if (!principal.team().equals(SlackEventHandler.teamId(envelope))) return;
        boolean asked = !deletion && !source.has("bot_id") && SlackMessageEvents.isMention(source, principal.account());
        var selected = access.addressed(principal, 0, channel, root).orElse(null);
        var state = selected == null
                ? null
                : integration
                        .current(client, Long.toString(selected.item()), Optional.of(root))
                        .orElse(null);
        if (selected == null || state == null) {
            if (asked) steps.unanswered(Unanswered.NOT_AVAILABLE);
            return;
        }
        if (!deletion
                && !access.stored(
                        principal,
                        selected,
                        stamp,
                        SlackChannelEvents.author(event),
                        source.path("text").asString(""),
                        SlackTs.toInstant(source.path("edited").path("ts").asString("")))) return;
        IntegrationEvents.deliver(
                integration,
                new SlackMessageEvents.Channel(
                        event,
                        principal.account(),
                        selected.item(),
                        state.version().value()),
                delivery,
                steps,
                transactions,
                routing,
                clients::open);
    }
}
