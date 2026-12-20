package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;

/**
 * Withdraws again, after a database restore, a Slack participant who opted out of channel-message collection after the
 * recovery point, as the erasure recovery manifest lists it. The step works while Slack is turned off, and writes no
 * new journal fact: the replay record already holds the original one.
 */
public interface RestoredSlackParticipants {

    /**
     * Stores the opt-out unless the restore holds the same or a later choice. Then erases what the live opt-out erases:
     * the collected channel messages of the Slack user, the durable actions that address them and, when the restored
     * identity link names an account, the conversation feedback about that account. Each part is idempotent.
     *
     * @param decidedAt the time of the person's choice, which orders it against a later opt-in
     */
    void withdrawAgain(long workspaceId, String slackTeamId, String slackUserId, Instant decidedAt);
}
