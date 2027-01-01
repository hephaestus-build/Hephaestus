package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackEventResources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the event subject and the delivery key of a Slack delivery. The unified {@code /webhooks/slack}
 * receiver publishes every verified Slack Events API callback to a flat Slack stream:
 * {@code slack.<team>.<scope>.<event>}.
 */
@Component
public class SlackSubjectKeyDeriver {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String PLACEHOLDER = "?";
    private static final String SUBJECT_PREFIX = "slack.";

    /** The notices that a team removed the app, that its token ended, or that it deleted a channel. */
    private static final Set<String> REMOVALS =
            Set.of("app_uninstalled", "tokens_revoked", "channel_deleted", "group_deleted");

    /** The delivery key of a body, also of one that is no JSON. */
    public String deriveDedupKey(byte[] body) {
        try {
            return dedupIdFor(MAPPER.readTree(body));
        } catch (Exception e) {
            return "slack-" + sha256TruncatedHex(body);
        }
    }

    /** Reads the event in a verified Slack Events API envelope. */
    public VerifiedEvent read(UUID app, JsonNode root) {
        String team = teamId(root);
        return new VerifiedEvent(
                subjectFor(root),
                team.isEmpty() ? null : new Team(PersonSourceNamespace.SLACK_URL, team, app),
                onlyRemoves(root.path("event")),
                source(root.path("event")));
    }

    /** A removal of the app, or a deletion. None of their handlers asks Slack anything. */
    private static boolean onlyRemoves(JsonNode event) {
        return REMOVALS.contains(eventType(event))
                || ("message".equals(event.path("type").asString(""))
                        && "message_deleted".equals(event.path("subtype").asString("")));
    }

    /** The message that the event brings, edits or deletes. */
    private static List<String> source(JsonNode event) {
        String subtype = event.path("subtype").asString("");
        if (!"message".equals(event.path("type").asString(""))) return List.of();
        String channel = event.path("channel").asString("");
        String ts = switch (subtype) {
            case "message_changed" -> event.path("message").path("ts").asString("");
            case "message_deleted" ->
                firstNonBlank(
                        event.path("deleted_ts").asString(""),
                        event.path("previous_message").path("ts").asString(""));
            default -> event.path("ts").asString("");
        };
        return channel.isEmpty() || ts.isEmpty() ? List.of() : List.of(SlackEventResources.source(channel, ts));
    }

    /**
     * Each click has its own trigger and time. So the same content is the same click, also under a new signature, and the
     * key names no person.
     */
    public String deriveClickKey(byte[] click) {
        return "slack-click-" + sha256TruncatedHex(click);
    }

    /** Reads a click. Its subject names the team and no person, and a person can withdraw while the workspace is paused. */
    public VerifiedEvent readClick(UUID app, JsonNode click) {
        String type = click.path("type").asString("");
        if (type.isBlank()) throw new IllegalArgumentException("A click has a type");
        String team = click.path("team").path("id").asString("");
        return new VerifiedEvent(
                SUBJECT_PREFIX + sanitize(team) + ".workspace." + sanitize(type),
                team.isEmpty() ? null : new Team(PersonSourceNamespace.SLACK_URL, team, app),
                false,
                true,
                List.of());
    }

    /** Build a event subject from a Slack Events API envelope. */
    public String subjectFor(JsonNode root) {
        JsonNode event = root == null ? null : root.path("event");
        String team = sanitize(teamId(root));
        String eventType = eventType(event);
        String scope = scopeFor(event, eventType);
        return SUBJECT_PREFIX + team + "." + sanitize(scope) + "." + sanitize(eventType);
    }

    /** Build the provider delivery key. Slack's {@code event_id} is stable across retries. */
    public String dedupIdFor(JsonNode root) {
        String eventId = root == null ? "" : root.path("event_id").asString("");
        if (!eventId.isBlank()) {
            return "slack-" + eventId;
        }
        String team = teamId(root);
        JsonNode event = root == null ? null : root.path("event");
        String composite = team + "|"
                + eventType(event)
                + "|"
                + textAt(event, "event_ts")
                + "|"
                + textAt(event, "ts")
                + "|"
                + textAt(event, "deleted_ts")
                + "|"
                + textAt(event, "channel")
                + "|"
                + textAt(event, "user")
                + "|"
                + textAt(event, "subtype")
                + "|"
                + textAt(event == null ? null : event.path("previous_message"), "ts")
                + "|"
                + textAt(event == null ? null : event.path("message"), "ts");
        return "slack-" + sha256TruncatedHex(composite.getBytes(StandardCharsets.UTF_8));
    }

    private static String textAt(@Nullable JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        return node.path(field).asString("");
    }

    /** The team of a Slack envelope. A shared channel can name it only in its first authorization. */
    public static String teamId(@Nullable JsonNode root) {
        if (root == null) {
            return "";
        }
        String team = root.path("team_id").asString("");
        if (!team.isBlank()) {
            return team;
        }
        JsonNode firstAuthorization = root.path("authorizations").path(0);
        return firstAuthorization.path("team_id").asString("");
    }

    private static String eventType(@Nullable JsonNode event) {
        if (event == null || event.isMissingNode() || event.isNull()) {
            return "unknown";
        }
        String type = event.path("type").asString("");
        if ("message".equals(type)) {
            String channelType = event.path("channel_type").asString("");
            if ("im".equals(channelType)) {
                return "message_im";
            }
            if ("channel".equals(channelType) || "group".equals(channelType)) {
                return "message";
            }
            return "message_" + (channelType.isBlank() ? "unknown" : channelType);
        }
        return type.isBlank() ? "unknown" : type;
    }

    private static String scopeFor(@Nullable JsonNode event, String eventType) {
        if (event == null || event.isMissingNode() || event.isNull()) {
            return "workspace";
        }
        if (eventType.startsWith("reaction_") || eventType.startsWith("file_")) return "workspace";
        return switch (eventType) {
            case "message" -> event.path("channel").asString("");
            // An edit names its author only in the message, and it must keep its place after that message.
            case "message_im", "app_home_opened" ->
                firstNonBlank(
                        event.path("user").asString(""),
                        event.path("message").path("user").asString(""),
                        event.path("channel").asString(""));
            case "member_joined_channel", "member_left_channel" ->
                event.path("channel").asString("");
            case "app_uninstalled", "tokens_revoked" -> "workspace";
            default ->
                firstNonBlank(
                        event.path("channel").asString(""), event.path("user").asString(""), "workspace");
        };
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String sanitize(String value) {
        if (value == null || value.isEmpty()) return PLACEHOLDER;
        return value.replace('.', '~');
    }

    private static String sha256TruncatedHex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (data != null) md.update(data);
            String hex = HexFormat.of().formatHex(md.digest());
            return hex.length() <= 32 ? hex : hex.substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
