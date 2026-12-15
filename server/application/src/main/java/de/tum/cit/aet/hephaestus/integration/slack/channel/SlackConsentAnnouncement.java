package de.tum.cit.aet.hephaestus.integration.slack.channel;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import java.util.UUID;

/** The payload of a {@code SLACK_CONSENT} action: the public announcement that enables ingestion once confirmed. */
public record SlackConsentAnnouncement(
        String channelId,
        String teamId,
        long channelRowId,
        long requestId,
        UUID marker,
        String oldestTs,
        boolean retry) {

    private static final String KEY_PREFIX = "slack_consent:";

    public static String idempotencyKey(long workspaceId, long requestId) {
        return KEY_PREFIX + workspaceId + ":" + requestId;
    }

    /** The delivery key of the action of one activation request, as the outbox derives it. */
    static String deliveryKey(long workspaceId, long requestId) {
        return DeliveryKeys.key(DeliveryKeys.Kind.CHANNEL, workspaceId, idempotencyKey(workspaceId, requestId));
    }

    public static long requestId(String idempotencyKey) {
        return Long.parseLong(idempotencyKey.substring(idempotencyKey.lastIndexOf(':') + 1));
    }
}
