package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/** Whether an earlier team review can still cite a stored revision. */
public interface TeamGuidanceReads {
    State revision(long workspaceId, UUID teamId, UUID revisionId, long readerAccountId);

    enum State {
        /** The reader may see the feedback that used it. */
        READABLE,
        /** Its evidence is suppressed or it rests on a review the reader may not read. */
        UNAVAILABLE,
        /** Its evidence ended or went, so it no longer holds text a member may read. */
        STALE,
        /** A later revision of the same guidance replaced it. */
        SUPERSEDED,
        /** The team's guidance on the practice was retired. */
        RETIRED,
        /** No such guidance for this team and workspace, or the reader is not a member. */
        MISSING
    }
}
