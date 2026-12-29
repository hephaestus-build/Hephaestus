package de.tum.cit.aet.hephaestus.mentor.provider.slack;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import java.util.Optional;

public interface ChannelReaders {
    /** Check the reader outside the transaction that opens the message. */
    Optional<Proof> check(long workspaceId, long reader, long threadId);

    interface Proof {
        /** Recheck the identity and connection in the same snapshot as the message. */
        boolean permits(long reader, MessageTeam team, String channel);
    }
}
