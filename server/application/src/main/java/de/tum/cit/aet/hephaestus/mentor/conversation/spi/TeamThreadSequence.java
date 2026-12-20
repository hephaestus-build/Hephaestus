package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.util.UUID;

/** The positions of the messages of a team thread, which are dense and in commit order. */
public interface TeamThreadSequence {
    /**
     * Takes the next position of the thread and keeps the thread locked until the caller's transaction ends. The caller
     * inserts the message at this position in the same transaction, or the thread keeps a gap. Requires a transaction.
     *
     * @throws IllegalStateException if the workspace has no such thread
     */
    long next(long workspaceId, UUID threadId);
}
