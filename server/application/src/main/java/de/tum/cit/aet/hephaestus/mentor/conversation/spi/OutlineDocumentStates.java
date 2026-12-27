package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.util.Collection;
import java.util.Set;

/**
 * Which mirrored Outline documents still hold their words. A turn's handoff asks it before it binds the documents
 * archive, and a turn's end asks it before it stores what the attempt wrote. Both run after the workspace's context
 * fence, so an erasure that committed before is visible. The build of the review attempts asks it without the fence, to
 * decide which titles to give. An erasure can commit after that answer, so the handoff checks these documents again.
 */
public interface OutlineDocumentStates {
    /** The ids among these that name a document of the workspace that is not tombstoned or gone. A plain read. */
    Set<Long> live(long workspaceId, Collection<Long> documentIds);
}
