package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What people wrote on the work that one source-control tool stores, under the rules of {@link ToolStoredWork}. The
 * newest entry is first, and of two entries of one time the one with the higher id. An entry without a time is before
 * all others.
 */
public interface ToolStoredDiscussions {
    /** How much of the discussion of an issue or a change is stored. */
    Optional<StoredDiscussion> state(long workId);

    /** The comments on the work itself. */
    List<StoredMessage> messages(long workId);

    /** The newest {@code limit} comments on the lines of a change. */
    List<StoredLineComment> lineComments(long changeId, int limit);

    /** The threads on the lines of a change, by id. */
    List<StoredThread> threads(long changeId);

    /** The reviews of a change without the pending ones. */
    List<StoredReview> reviewsOf(long changeId);

    /**
     * Those of {@code entries} that this work still has. A comment without words counts as removed, and so does a linked
     * issue in a repository that the workspace does not have.
     */
    Set<DiscussionEntries.Entry> present(long workspaceId, long workId, Set<DiscussionEntries.Entry> entries);
}
