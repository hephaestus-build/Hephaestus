package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The signed routing fields of one event in a DM with the app: a new message, an edit or a delete. The message text
 * takes no part in admission, so no quoted text or link in it can name a route.
 *
 * @param sourceTs the message's own {@code ts}, which stays the same through its edits and its delete
 * @param revision the {@code ts} of this version of the message
 * @param author the message's author, who for an edit or a delete is not always the person who made the change
 * @param threadRoot the thread parent's {@code ts}; null for a top-level message
 * @param fromApp whether Hephaestus or another app posted the message
 */
record SlackMentorEvent(
        IngressKind kind,
        String eventId,
        String teamId,
        String channelId,
        String sourceTs,
        String revision,
        @Nullable String author,
        @Nullable String threadRoot,
        boolean fromApp,
        Instant occurredAt) {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9]{1,64}");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{10}\\.[0-9]{6}");

    /**
     * Empty for every other delivery of the team, and for a DM event whose routing fields are missing, malformed or
     * contradict each other.
     *
     * @param team the team of the connection that the delivery came through
     * @param botUserId the user as whom Hephaestus posts there
     */
    static Optional<SlackMentorEvent> from(JsonNode envelope, String team, @Nullable String botUserId) {
        JsonNode event = envelope.path("event");
        if (!"event_callback".equals(text(envelope, "type")) || !"message".equals(text(event, "type"))) {
            return Optional.empty();
        }
        String eventId = identifier(envelope, "event_id");
        String teamId = envelope.has("team_id")
                ? identifier(envelope, "team_id")
                : identifier(envelope.path("authorizations").path(0), "team_id");
        String channelId = identifier(event, "channel");
        if (eventId == null || teamId == null || channelId == null || !teamId.equals(team)) {
            return Optional.empty();
        }
        String subtype = text(event, "subtype");
        IngressKind kind = switch (subtype == null ? "" : subtype) {
            case "", "thread_broadcast" -> IngressKind.MESSAGE;
            case "message_changed" -> IngressKind.MESSAGE_EDITED;
            case "message_deleted" -> IngressKind.MESSAGE_DELETED;
            default -> null;
        };
        // Slack names the channel type on every new message, but not always on a change to one.
        String channelType = text(event, "channel_type");
        if (kind == null
                || !channelId.startsWith("D")
                || !("im".equals(channelType) || (channelType == null && kind != IngressKind.MESSAGE))) {
            return Optional.empty();
        }
        JsonNode source = switch (kind) {
            case MESSAGE_EDITED -> event.path("message");
            case MESSAGE_DELETED -> event.path("previous_message");
            default -> event;
        };
        if (source.has("channel") && !channelId.equals(identifier(source, "channel"))) {
            return Optional.empty();
        }
        String author = identifier(source, "user");
        if (author == null && (kind == IngressKind.MESSAGE || source.has("user"))) {
            return Optional.empty();
        }
        String ownTs = timestamp(source, "ts");
        String sourceTs = kind == IngressKind.MESSAGE_DELETED ? timestamp(event, "deleted_ts") : ownTs;
        String threadTs = timestamp(source, "thread_ts");
        if (sourceTs == null
                || (source.has("ts") && !sourceTs.equals(ownTs))
                || (source.has("thread_ts") && threadTs == null)
                || SlackTs.compare(threadTs, sourceTs) > 0) {
            return Optional.empty();
        }
        // Slack also sends message_changed when a reply changes its parent's thread summary; only an edit carries
        // "edited".
        String revision = switch (kind) {
            case MESSAGE_EDITED -> timestamp(source.path("edited"), "ts");
            case MESSAGE_DELETED -> timestamp(event, "event_ts");
            default -> sourceTs;
        };
        Instant occurredAt = SlackTs.toInstant(revision);
        if (revision == null || occurredAt == null || SlackTs.compare(revision, sourceTs) < 0) {
            return Optional.empty();
        }
        boolean fromApp = source.hasNonNull("bot_id")
                || source.hasNonNull("bot_profile")
                || source.hasNonNull("app_id")
                || (author != null && author.equals(botUserId));
        return Optional.of(new SlackMentorEvent(
                kind,
                eventId,
                teamId,
                channelId,
                sourceTs,
                revision,
                author,
                sourceTs.equals(threadTs) ? null : threadTs,
                fromApp,
                occurredAt));
    }

    private static @Nullable String identifier(JsonNode node, String field) {
        String value = text(node, field);
        return value != null && ID.matcher(value).matches() ? value : null;
    }

    private static @Nullable String timestamp(JsonNode node, String field) {
        String value = text(node, field);
        return value != null && TIMESTAMP.matcher(value).matches() ? value : null;
    }

    private static @Nullable String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}
