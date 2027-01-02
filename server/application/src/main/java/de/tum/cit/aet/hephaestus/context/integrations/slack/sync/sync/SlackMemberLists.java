package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** Keeps the members of a channel that a read of Slack found. */
public interface SlackMemberLists {
    /**
     * Stores the whole answer of Slack. The caller holds the people ({@link LinkedPeople#hold}) and then the channel row.
     *
     * @param askedAt before the first question to Slack
     */
    void store(SlackMonitoredChannel asked, List<String> users, Instant askedAt, boolean publicChannel);

    /** Who of a Slack team linked their Slack account. A link belongs to the account, not to a workspace. */
    interface LinkedPeople {
        /**
         * The people among these who use Hephaestus and linked this Slack account. A removal of one of them waits until the
         * caller's transaction ends. Call it before the channel row is locked, because a removal takes the people first.
         */
        List<String> hold(String team, Collection<String> slackUserIds);
    }
}
