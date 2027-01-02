package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The payload of a {@code SLACK_NOTICE} action: a Slack message that has no PostgreSQL conversation entry.
 *
 * @param messageTs the message, or the edit of it, that the notice answers
 * @param originalTs the message itself when {@code messageTs} is an edit of it
 * @param permit what the switches of Mentoring said when the notice was decided
 * @param always whether the notice goes out whatever those switches say
 */
public record SlackNotice(
        String channelId,
        @Nullable String threadTs,
        String messageTs,
        String text,
        boolean linkAccount,
        @Nullable String originalTs,
        @Nullable Permit permit,
        boolean always) {
    /**
     * @param connectionId the Slack connection that the notice uses
     * @param timesOff how often private conversations were turned off, or null when they were off
     */
    record Permit(long connectionId, @Nullable Long timesOff) {}

    public SlackNotice(
            String channelId, @Nullable String threadTs, String messageTs, String text, boolean linkAccount) {
        this(channelId, threadTs, messageTs, text, linkAccount, null, null, false);
    }

    /** The same notice as an answer to the message {@code ts}, which {@link #messageTs()} may be an edit of. */
    SlackNotice answering(String ts) {
        return new SlackNotice(channelId, threadTs, messageTs, text, linkAccount, ts, permit, always);
    }

    SlackNotice permitted(@Nullable Permit permit) {
        return new SlackNotice(channelId, threadTs, messageTs, text, linkAccount, originalTs, permit, always);
    }

    SlackNotice sentAlways() {
        return new SlackNotice(channelId, threadTs, messageTs, text, linkAccount, originalTs, null, true);
    }

    /** From when a post of this notice can be in Slack. */
    String postedAfter() {
        return Objects.requireNonNullElse(originalTs, messageTs);
    }
}
