package de.tum.cit.aet.hephaestus.mentor.slack.events;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Pre-conversation input guard for inbound Slack DMs. It decides whether a message should run a conversation turn, receive a
 * fixed reply, or be ignored before it reaches the conversation.
 *
 * <p>The default implementation is deliberately small: {@link KeywordSlackConversationInputGuard} only matches a few
 * explicit English phrases. An {@link Action#ALLOW} result means "no guard rule matched", not "the message is safe".
 */
public interface SlackConversationInputGuard {
    /** How the conversation DM flow should handle the message. */
    enum Action {
        /** Run a normal conversation turn. */
        ALLOW,
        /** Send {@link Verdict#responseText()} and do not run a conversation turn. */
        REPLY,
        /** Do not reply and do not run a conversation turn. */
        IGNORE,
    }

    /**
     * @param action how to handle the message
     * @param responseText fixed reply text for {@link Action#REPLY}; {@code null} otherwise
     */
    record Verdict(Action action, @Nullable String responseText) {
        public boolean allowsConversationTurn() {
            return action == Action.ALLOW;
        }
    }

    /** Decide how to handle one inbound DM body sent to this workspace. Never returns {@code null}. */
    Verdict decide(long workspaceId, String text);

    /** The fixed reply that points to human help, if the text asks for one. It is empty for every other text. */
    Optional<String> supportReply(long workspaceId, String text);
}
