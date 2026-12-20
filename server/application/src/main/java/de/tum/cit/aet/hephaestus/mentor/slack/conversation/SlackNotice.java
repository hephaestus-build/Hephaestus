package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.Kind;
import org.jspecify.annotations.Nullable;

/** The payload of a {@code SLACK_NOTICE} action: a direct message that has no conversation entry. */
public record SlackNotice(
        String channelId, @Nullable String threadTs, String messageTs, String text, boolean linkAccount) {
    String deliveryKey(long workspaceId, String teamId) {
        return DeliveryKeys.key(
                Kind.NOTIFY, workspaceId, "slack:" + teamId + ":" + channelId + ":" + messageTs, channelId);
    }
}
