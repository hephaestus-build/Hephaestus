package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;

/**
 * Erases again, after a restore, the old words of a Slack message that its author edited or deleted in
 * Slack after the recovery point, as the erasure recovery manifest lists it.
 */
public interface RestoredSlackMessageChanges {

    /**
     * A deleted message is tombstoned again. An edited message loses its restored words and keeps no edit time, so the
     * next history read of its channel stores the words that Slack shows then.
     *
     * @return whether it erased: false when the restore has no such message in the workspace or its words are gone
     */
    boolean eraseAgain(long workspaceId, long messageId, boolean deleted);

    /**
     * Removes a message to Hephaestus from the session that holds it, with what rests on it. An edited message goes
     * too: the fact has no words, so nothing could replace the old ones.
     *
     * @param message the ID that Slack gave the message in {@code channelId}
     * @param at when its author changed it
     */
    void forgetAgain(long workspaceId, String slackTeamId, String channelId, String message, Instant at);
}
