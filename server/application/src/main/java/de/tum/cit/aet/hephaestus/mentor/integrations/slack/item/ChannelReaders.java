package de.tum.cit.aet.hephaestus.mentor.integrations.slack.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository.SettledCandidateRow;
import de.tum.cit.aet.hephaestus.work.spi.ThreadDiscussion;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

public interface ChannelReaders {
    /** Check the reader outside the transaction that opens the message. */
    Optional<Proof> check(long workspaceId, long reader, long threadId);

    /** Membership checks are shared only within this batch and the same consent epoch. */
    Optional<Batch> checkBatch(long workspaceId, long reader, Collection<Long> threadIds);

    record Checked(MessageTeam team, SettledCandidateRow thread) {}

    interface Batch {
        /** Revalidate every checked row against the same local transaction as the disclosure. */
        Map<Long, Checked> recheck();
    }

    /** Recheck a single admitted page without retaining the provider response. */
    Map<String, SlackMessageDetails> confirm(MessageTeam team, String channel, ThreadDiscussion.Discussion discussion);

    interface Proof {
        /** Recheck the identity and connection in the same snapshot as the message. */
        boolean permits(long reader, MessageTeam team, String channel);
    }
}
