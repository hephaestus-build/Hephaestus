package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaRecovery;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
record FigmaMissedEvents(ConnectionWebhooks webhooks, JsonMapper json, ObjectProvider<ProviderEventReceiver> inbox)
        implements FigmaRecovery {
    @Override
    public Optional<Subscription> subscription(Receiver receiver, UUID selection, String scope, String file) {
        var set = webhooks.find(receiver.workspaceId(), receiver.connectionId());
        var route = set.route();
        if (route == null) return Optional.empty();
        String prefix = selection + "/" + scope + "/";
        var comments = hook(set, prefix + "FILE_COMMENT");
        var updates = hook(set, prefix + "FILE_UPDATE");
        if (comments.isEmpty() || updates.isEmpty()) return Optional.empty();
        return Optional.of(new Subscription() {
            @Override
            public void version(String revision, Instant at) {
                receive(updates.orElseThrow(), "FILE_UPDATE", revision, at);
            }

            @Override
            public void comment(String id, Instant at) {
                receive(comments.orElseThrow(), "FILE_COMMENT", id, at);
            }

            private void receive(WebhookSet.Hook hook, String name, String change, Instant at) {
                var body = json.createObjectNode()
                        .put("event_type", name)
                        .put("webhook_id", hook.nativeId())
                        .put("file_key", file)
                        .put("timestamp", at.toString())
                        .put("hook", hook.id().toString());
                if (name.equals("FILE_COMMENT")) body.put("comment_id", change);
                String key = FigmaDeliveries.key(hook.id(), file, name, change);
                var event = new VerifiedEvent(
                        "figma." + hook.nativeId() + "." + name,
                        new VerifiedEvent.Subscription(hook.nativeId(), route),
                        false,
                        List.of(file));
                var reception =
                        inbox.getObject().receive(IntegrationKind.FIGMA, event, key, json.writeValueAsBytes(body));
                if (reception instanceof ProviderEventReceiver.Reception.Unread)
                    throw new IllegalStateException("No handler for Figma events");
            }
        });
    }

    private static Optional<WebhookSet.Hook> hook(WebhookSet set, String subscription) {
        return set.hooks().stream()
                .filter(h -> subscription.equals(h.subscription()))
                .findFirst();
    }
}
