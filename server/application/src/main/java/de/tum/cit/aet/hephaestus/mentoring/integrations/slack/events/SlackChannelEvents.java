package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The Slack events that bring a channel message or its edit, and who wrote it. Also used while Slack is turned off. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackChannelEvents {
    private final StoredEvents storedEvents;
    private final ObjectMapper mapper;

    /** Every message that Slack does not mark as one in a DM with the app. */
    public static boolean isChannelMessage(JsonNode event) {
        return "message".equals(event.path("type").asString(""))
                && !"im".equals(event.path("channel_type").asString(""));
    }

    public static boolean isEdit(JsonNode event) {
        return "message_changed".equals(event.path("subtype").asString(""));
    }

    /** Slack keeps the place of a deleted message that has replies, and sends its deletion as a change. */
    public static boolean isDeletion(JsonNode event) {
        return "message_deleted".equals(event.path("subtype").asString(""))
                || (isEdit(event)
                        && "tombstone"
                                .equals(event.path("message").path("subtype").asString("")));
    }

    /** The new message, or the edited one. */
    public static JsonNode message(JsonNode event) {
        return isEdit(event) ? event.path("message") : event;
    }

    /** The Slack user who wrote the message; blank when Slack names none. */
    public static String author(JsonNode event) {
        return message(event).path("user").asString("");
    }

    /**
     * Ends the stored channel messages and edits by these Slack users that no server handled yet. The caller holds the
     * decision of each user, so none of their messages arrives meanwhile, and has not touched their stored messages:
     * the handler of an edit takes its event before the message.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endWaiting(long workspaceId, String teamId, Collection<String> authors) {
        storedEvents.endNaming(workspaceId, IntegrationKind.SLACK, authors, content -> {
            var root = mapper.readTree(content);
            if (!teamId.equals(root.path("team_id").asString(""))) return false;
            var event = root.path("event");
            return isChannelMessage(event) && authors.contains(author(event));
        });
    }
}
