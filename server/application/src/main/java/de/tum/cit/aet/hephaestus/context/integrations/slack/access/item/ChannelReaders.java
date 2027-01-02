package de.tum.cit.aet.hephaestus.context.integrations.slack.access.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository.SettledCandidateRow;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Who may read the threads of a Slack channel. This is the only home of the rule. The channel is admitted, and the reader
 * is a member of the workspace who linked their Slack account of the team. Slack answers at the time of reading that they
 * can open the channel: a full member of the team opens each public channel, and a guest or a reader of a private
 * channel must be in it. Before the channel was told so ({@code readersNoticeAt}), the reader must also have written in
 * the thread. A refusal, a failure and an answer that comes too late withhold. No role is an exception.
 */
public interface ChannelReaders {
    /** Check the reader outside the transaction that opens the message. */
    Optional<Proof> check(long workspaceId, long reader, long threadId);

    /** Membership checks are shared only within this batch and the same consent epoch. */
    Optional<Batch> checkBatch(long workspaceId, long reader, Collection<Long> threadIds);

    /** Asks about every admitted channel once, for a list or a count. */
    Open open(long workspaceId, long reader);

    /** @param restricted whether Slack opens the channel only to its members */
    record Channel(long connectionId, String teamId, String channelId, boolean restricted) {}

    interface Open {
        /** The channels that Slack opened. A query filters by them and still rechecks its threads. */
        Set<Channel> channels();

        /**
         * The connections with a channel for which Slack gave no answer in time, so that threads can be missing. A
         * refusal is an answer. It never says which channel.
         */
        Set<Long> unanswered();

        /** {@link Batch#recheck()} for these threads, without another question to Slack. */
        Map<Long, Checked> recheck(Collection<Long> threadIds);
    }

    record Checked(MessageTeam team, SettledCandidateRow thread) {}

    interface Batch {
        /** Revalidate every checked row against the same local transaction as the disclosure. */
        Map<Long, Checked> recheck();
    }

    /** The keys identify exact matches, including plain messages without reactions or files. */
    Map<String, SlackMessageDetails> confirm(MessageTeam team, String channel, ThreadDiscussion.Discussion discussion);

    interface Proof {
        /** Recheck the identity and connection in the same snapshot as the message. */
        boolean permits(long reader, MessageTeam team, String channel);
    }
}
