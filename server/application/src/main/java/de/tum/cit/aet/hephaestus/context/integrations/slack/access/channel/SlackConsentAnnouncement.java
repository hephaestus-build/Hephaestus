package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The payload of a {@code SLACK_CONSENT} action: the public announcement that enables ingestion once confirmed.
 *
 * @param readers whether an active channel is told who can read it. Absent for an activation, whose text says it too.
 */
public record SlackConsentAnnouncement(
        String channelId,
        String teamId,
        long channelRowId,
        long requestId,
        UUID marker,
        String oldestTs,
        boolean retry,
        @Nullable Boolean readers) {

    private static final String KEY_PREFIX = "slack_consent:";

    // The stored history window starts before activation to allow for the difference between the two clocks.
    private static final Duration READBACK_CLOCK_MARGIN = Duration.ofMinutes(15);

    static String readFrom(Instant firstActivation) {
        return SlackTs.ofInstant(firstActivation.minus(READBACK_CLOCK_MARGIN));
    }

    public boolean forReaders() {
        return Boolean.TRUE.equals(readers);
    }

    /** When the channel was first asked to be told; a retry looks for a post since then. */
    public @Nullable Instant firstActivation() {
        var oldest = SlackTs.toInstant(oldestTs);
        return oldest == null ? null : oldest.plus(READBACK_CLOCK_MARGIN);
    }

    public static String idempotencyKey(long workspaceId, long requestId) {
        return KEY_PREFIX + workspaceId + ":" + requestId;
    }

    /** The delivery key of the action of one activation request, as the outbox derives it. */
    public static String deliveryKey(long workspaceId, long requestId) {
        return DeliveryKeys.key(DeliveryKeys.Kind.CHANNEL, workspaceId, idempotencyKey(workspaceId, requestId));
    }

    public static long requestId(String idempotencyKey) {
        return Long.parseLong(idempotencyKey.substring(idempotencyKey.lastIndexOf(':') + 1));
    }
}
