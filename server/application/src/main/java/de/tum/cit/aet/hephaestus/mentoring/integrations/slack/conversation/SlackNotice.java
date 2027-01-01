package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The payload of a {@code SLACK_NOTICE} action: a Slack message that has no PostgreSQL conversation entry.
 *
 * @param messageTs the message, or the edit of it, that the notice answers
 * @param originalTs the message itself when {@code messageTs} is an edit of it
 */
public record SlackNotice(
        String channelId,
        @Nullable String threadTs,
        String messageTs,
        String text,
        boolean linkAccount,
        @Nullable String originalTs,
        @Nullable ConversationSource personal) {
    /** Hephaestus's answer to a direct message. {@code key} is the key that the session wrote before the call. */
    public record ConversationSource(String team, String user, long account, String key) {}

    public SlackNotice(
            String channelId,
            @Nullable String threadTs,
            String messageTs,
            String text,
            boolean linkAccount,
            @Nullable String originalTs) {
        this(channelId, threadTs, messageTs, text, linkAccount, originalTs, null);
    }

    public SlackNotice(
            String channelId, @Nullable String threadTs, String messageTs, String text, boolean linkAccount) {
        this(channelId, threadTs, messageTs, text, linkAccount, null);
    }

    /** The same notice as an answer to the message {@code ts}, which {@link #messageTs()} may be an edit of. */
    SlackNotice answering(String ts) {
        return new SlackNotice(channelId, threadTs, messageTs, text, linkAccount, ts);
    }

    /** From when a post of this notice can be in Slack. */
    String postedAfter() {
        return Objects.requireNonNullElse(originalTs, messageTs);
    }
}
