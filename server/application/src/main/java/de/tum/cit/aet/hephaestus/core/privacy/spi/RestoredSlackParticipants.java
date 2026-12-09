package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Instant;

/**
 * Withdraws again, after a database restore, a Slack participant who opted out of channel-message collection after the
 * recovery point, as the erasure recovery manifest lists it. The step works while Slack is turned off, and writes no
 * new journal fact: the replay record already holds the original one.
 */
public interface RestoredSlackParticipants {

    /**
     * Stores the opt-out unless the restore holds the same or a later choice, then erases the collected channel messages
     * of the Slack user in the workspace. Each part is idempotent.
     *
     * @param decidedAt the time of the person's choice, which orders it against a later opt-in
     */
    void withdrawAgain(long workspaceId, String slackUserId, Instant decidedAt);
}
