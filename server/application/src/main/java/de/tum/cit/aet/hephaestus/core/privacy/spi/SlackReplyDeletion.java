package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Deletes one of Hephaestus's own Slack messages, named by the locator that {@link PersonConversationReplies} gives, for
 * an erasure that also removes the reply. Absent on an instance that does not run the Slack integration in this role.
 */
@FunctionalInterface
public interface SlackReplyDeletion {
    /** The person-data store that freezes the replies an erasure deletes, by their locators (#5447). */
    String STORE = "slack_reply_deletion";

    /** The one locator form that names a message: {@code slack:<team>/<channel>/<ts>?question=<entry id>}. */
    Pattern MESSAGE = Pattern.compile(
            "slack:(?<team>[A-Z0-9]+)/(?<channel>[A-Z0-9]+)/(?<ts>[0-9]+\\.[0-9]+)\\?question=[0-9a-f-]{36}");

    /** Whether {@code locator} names one message that a delete can reach. */
    static boolean namesMessage(String locator) {
        return MESSAGE.matcher(locator).matches();
    }

    /**
     * Deletes only the message that {@code locator} names, through the Slack connection that the workspace has for the
     * locator's team. Slack lets Hephaestus delete only its own messages. A locator without a message timestamp, or of
     * another form, is {@link Outcome.NotDeletable} without a Slack call. This calls Slack, so call it outside a
     * database transaction.
     *
     * @param admitAtSend asked once, after the connection to Slack is set up and just before the request leaves, as an
     *     outbox action's write fence; false sends nothing
     */
    Outcome delete(long workspaceId, String locator, BooleanSupplier admitAtSend);

    sealed interface Outcome {
        /** Slack confirmed the delete. */
        record Deleted() implements Outcome {}

        /** Slack holds no such message ({@code message_not_found}). */
        record AlreadyGone() implements Outcome {}

        /**
         * Nothing will delete it by this locator: Slack refuses, for example another author's message, or the workspace
         * has no usable connection for the team. Do not try again.
         *
         * @param code Slack's error code, or {@code invalid_locator}, {@code no_active_slack_connection} or
         *     {@code credential_unreadable}. {@code channel_not_found} is here, not {@link AlreadyGone}: the app may only
         *     have lost sight of a private channel, so the message is not proved gone.
         */
        record NotDeletable(String code) implements Outcome {}

        /**
         * Nothing is decided and a later call can succeed: a rate limit, a Slack or network failure, Silent Mode, a
         * refused admission, or a credential key that the instance does not hold now ({@code credential_key_missing}).
         * After a lost response the message can be deleted already.
         *
         * @param retryAfter how long Slack asks to wait, when it says so
         */
        record Transient(String code, @Nullable Duration retryAfter) implements Outcome {}
    }
}
