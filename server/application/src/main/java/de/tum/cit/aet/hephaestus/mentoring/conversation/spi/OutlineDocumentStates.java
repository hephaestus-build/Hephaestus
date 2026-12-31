package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Collection;
import java.util.Set;

/**
 * Which mirrored Outline documents still hold their words. A turn's handoff asks it before it binds the documents
 * archive, and a turn's end asks it before it stores what the attempt wrote. Both run after the workspace's context
 * fence, so an erasure that committed before is visible. The build of the review attempts asks it without the fence, to
 * decide which titles to give. An erasure can commit after that answer, so the handoff checks these documents again.
 */
public interface OutlineDocumentStates {
    boolean owns(ItemRef item);

    Collection<Long> matching(WorkspaceConnectionRef source, Collection<Long> ids);

    /** Only the rows of this Outline connection, including tombstones. */
    Collection<Long> stored(WorkspaceConnectionRef source);

    /** The ids among these that name a document of the workspace that the reader can still open. A plain read. */
    Set<Long> live(long workspaceId, long readerAccountId, Collection<Long> documentIds);
}
