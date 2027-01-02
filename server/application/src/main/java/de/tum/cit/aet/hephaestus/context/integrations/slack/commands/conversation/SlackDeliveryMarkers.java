package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackDeliveryMarkers implements DeliveryMarkers {
    private final MessageRequests access;
    private final SlackMessageService slack;

    @Override
    public boolean reads(Class<? extends MarkerTarget> kind) {
        return kind == SlackConversation.class;
    }

    @Override
    public Lookup find(long workspaceId, MarkerTarget target, String deliveryKey) {
        return switch (scan(workspaceId, target, deliveryKey)) {
            case Incomplete(var reason) -> new Unknown(reason);
            case Complete(var markers) ->
                markers.stream()
                        .filter(marker -> marker.key().equals(deliveryKey))
                        .<Lookup>map(marker -> new Found(marker.nativeRef(), List.of()))
                        .findFirst()
                        .orElseGet(Absent::new);
        };
    }

    @Override
    public Read read(long workspaceId, MarkerTarget target) {
        return scan(workspaceId, target, null);
    }

    private Read scan(long workspaceId, MarkerTarget target, @Nullable String soughtKey) {
        if (!(target instanceof SlackConversation conversation)) return new Incomplete("unsupported-target");
        var oldest = SlackTs.toInstant(conversation.oldestTs());
        var latest = SlackTs.toInstant(conversation.latestTs());
        if (oldest == null || (conversation.latestTs() != null && (latest == null || latest.isBefore(oldest))))
            return new Incomplete("invalid-target");
        try {
            var connection = access.findWithBot(workspaceId, conversation.team(), ConnectionPurpose.RESTORE_READBACK);
            if (connection.isEmpty()) return new Incomplete("no-binding");
            if (conversation.channel().startsWith("dm-user:")) {
                String prefix = "dm-user:" + conversation.team() + ":";
                if (!conversation.channel().startsWith(prefix) || conversation.threadTs() != null)
                    return new Incomplete("invalid-target");
                String user = conversation.channel().substring(prefix.length());
                if (!user.matches("[UW][A-Z0-9]+")) return new Incomplete("invalid-target");
                var dm = slack.findDeliveryDm(workspaceId, conversation.team(), user, connection.get());
                if (dm.isEmpty()) return new Complete(List.of());
                conversation = new SlackConversation(
                        conversation.team(), dm.get(), null, conversation.oldestTs(), conversation.latestTs());
            }
            var markers = new LinkedHashMap<String, Marker>();
            var cursors = new HashSet<String>();
            String cursor = null;
            boolean anchored = false;
            boolean unmarked = false;
            do {
                var page = slack.deliveryPage(workspaceId, conversation, connection.get(), cursor);
                for (var message : page.messages()) {
                    String ts = message.getTs();
                    var postedAt = SlackTs.toInstant(ts);
                    if (postedAt != null && !postedAt.isAfter(oldest)) anchored = true;
                    if (message.getUser() == null && SlackConversationPosts.hasDeliveryType(message))
                        return new Incomplete("unknown-author");
                    if (!connection.get().isBot(message.getUser())) continue;
                    if (ts == null || postedAt == null) return new Incomplete("invalid-timestamp");
                    if (postedAt.isBefore(oldest) || (latest != null && postedAt.isAfter(latest))) continue;
                    var payload = SlackConversationPosts.payload(message);
                    if (payload.isEmpty()) {
                        if (SlackConversationPosts.hasDeliveryType(message)) return new Incomplete("invalid-marker");
                        unmarked = true;
                        continue;
                    }
                    var delivery = payload.get();
                    var marker = new Marker(
                            delivery.key(),
                            ts,
                            null,
                            null,
                            delivery.gen(),
                            null,
                            delivery.kind().value(),
                            delivery.covers(),
                            false);
                    var previous = markers.putIfAbsent(marker.key(), marker);
                    if (previous != null && !previous.equals(marker)) return new Incomplete("duplicate-key");
                }
                cursor = page.nextCursor();
                if (cursor != null && !cursors.add(cursor)) return new Incomplete("history-truncated");
            } while (cursor != null);
            // A lookup can prove presence once it has checked every visible page for duplicates.
            boolean hasMatch = soughtKey != null && markers.containsKey(soughtKey);
            if (!hasMatch
                    && !anchored
                    && slack.deliveryConversationCreatedAt(workspaceId, conversation.channel(), connection.get())
                            .filter(created -> created.isAfter(oldest))
                            .isEmpty()) return new Incomplete("history-hidden");
            // Before delivery keys, a bot post did not name the source it covered.
            if (unmarked && markers.isEmpty()) return new Incomplete("unmarked-posts");
            return new Complete(List.copyOf(markers.values()));
        } catch (SlackSendException e) {
            return new Incomplete(e.slackError());
        } catch (CredentialUnreadableException | MissingCredentialKeyException e) {
            return new Incomplete("credential-unavailable");
        }
    }
}
