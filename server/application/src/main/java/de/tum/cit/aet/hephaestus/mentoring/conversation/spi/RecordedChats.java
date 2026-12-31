package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.Set;

/** Whose chat messages an answer could read: asked when a person is erased. */
public interface RecordedChats {
    /**
     * Each workspace that ever read a channel of a team of the person, also after that team was disconnected. The
     * retention deletes a message before the answers that used it, and then no row says who wrote there.
     */
    Set<Long> channelWorkspacesOf(PersonScope person);

    /** The workspaces of the stored threads among these. */
    Set<Long> workspacesOfThreads(Collection<Long> threadIds);

    /** The threads among these that the workspace stores with every message that was ever stored in them. */
    Set<Long> completeThreads(long workspaceId, Collection<Long> threadIds);
}
