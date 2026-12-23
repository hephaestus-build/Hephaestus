package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Deletes one of Hephaestus's own Slack messages, named by its locator, for an erasure that also removes the reply or
 * for a deleted question. Absent on an instance that does not run the Slack integration in this role.
 */
@FunctionalInterface
public interface SlackReplyDeletion {
    /** The person-data store that freezes the replies an erasure deletes, by their locators (#5447). */
    String STORE = "slack_reply_deletion";

    /**
     * Ends a locator whose channel is the conversation's DM of now, because the send recorded none. The reply can be in
     * an earlier DM, so no answer about this channel proves it gone.
     */
    String DM_UNRECORDED = "&dm=unrecorded";

    /**
     * The one locator form that names a message: {@code slack:<team>/<channel>/<ts>?question=<entry id>}, with
     * {@link #DM_UNRECORDED} where it applies.
     */
    Pattern MESSAGE = Pattern.compile(
            "slack:(?<team>[A-Z0-9]+)/(?<channel>[A-Z0-9]+)/(?<ts>[0-9]+\\.[0-9]+)\\?question=[0-9a-f-]{36}"
                    + "(?<unrecorded>" + DM_UNRECORDED + ")?");

    /**
     * One line for all answers in a DM that Slack may hold without having confirmed them:
     * {@code slack:<team>/<channel>?after=<ts of the first question>&answers=<count>}.
     */
    Pattern UNCONFIRMED = Pattern.compile("(?<dm>slack:[A-Z0-9]+/[A-Z0-9]+)\\?after=[0-9]+\\.[0-9]+&answers=[0-9]+");

    /**
     * The payload of an outbox action that deletes one reply. Exactly one of the two is set.
     *
     * @param reply the reply record of a person's erasure, which holds the locator and gets the outcome
     * @param locator the reply to a question that the person deleted. No record waits for its outcome.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Payload(@Nullable UUID reply, @Nullable String locator) {}

    /** The locator of a reply whose send recorded its DM. */
    static String locator(String team, String channel, String ts, String question) {
        return "slack:" + team + "/" + channel + "/" + ts + "?question=" + question;
    }

    /** Whether {@code locator} names one message that a delete can reach. */
    static boolean namesMessage(String locator) {
        return MESSAGE.matcher(locator).matches();
    }

    /** Whether {@code locator} stands for the unconfirmed answers of one DM. No delete can reach them. */
    static boolean listsUnconfirmed(String locator) {
        return UNCONFIRMED.matcher(locator).matches();
    }

    /** The DM whose unconfirmed answers {@code locator} stands for, or null when it stands for none. */
    static @Nullable String unconfirmedDm(String locator) {
        var line = UNCONFIRMED.matcher(locator);
        return line.matches() ? line.group("dm") : null;
    }

    /**
     * The message that a locator names, without its DM: its timestamp and its question. Without a recorded DM, the same
     * message has another locator once the conversation moves. A locator of another form stands for itself.
     */
    static String messageOf(String locator) {
        var message = MESSAGE.matcher(locator);
        if (!message.matches()) return locator;
        String named = message.group("unrecorded") == null
                ? locator
                : locator.substring(0, locator.length() - DM_UNRECORDED.length());
        return named.substring(named.lastIndexOf('/'));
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

        /** Slack holds no such message ({@code message_not_found}) in the DM that the send recorded. */
        record AlreadyGone() implements Outcome {}

        /**
         * Nothing will delete it by this locator: Slack refuses, for example another author's message, or the workspace
         * has no usable connection for the team. Do not try again.
         *
         * @param code Slack's error code, or {@code invalid_locator}, {@code no_active_slack_connection} or
         * {@code credential_unreadable}. {@code channel_not_found} is here, not {@link AlreadyGone}: the app may only
         * have lost sight of a private channel, so the message is not proved gone. So is {@code message_not_found} for
         * a locator with {@link #DM_UNRECORDED}: the message can be in an earlier DM.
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
