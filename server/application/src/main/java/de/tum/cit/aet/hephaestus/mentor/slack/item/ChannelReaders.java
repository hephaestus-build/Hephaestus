package de.tum.cit.aet.hephaestus.mentor.slack.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

public interface ChannelReaders {
    /** Check the reader outside the transaction that opens the message. */
    Optional<Proof> check(long workspaceId, long reader, long threadId);

    /** Membership checks are shared only within this batch and the same consent epoch. */
    Map<Long, Proof> checkBatch(long workspaceId, long reader, Collection<Long> threadIds);

    interface Proof {
        /** Recheck the identity and connection in the same snapshot as the message. */
        boolean permits(long reader, MessageTeam team, String channel);
    }
}
