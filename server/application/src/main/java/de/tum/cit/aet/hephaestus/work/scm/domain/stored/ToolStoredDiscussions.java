package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import java.util.List;
import java.util.Set;

/** What people wrote on the work that one source-control tool stores, under the rules of {@link ToolStoredWork}. */
public interface ToolStoredDiscussions {
    IntegrationKind kind();

    /** The comments on the work itself, the oldest first. */
    List<StoredMessage> messages(long workId);

    /** The newest {@code limit} comments on the lines of a change, the oldest first. */
    List<StoredLineComment> lineComments(long changeId, int limit);

    List<StoredThread> threads(long changeId);

    /** The reviews of a change, the oldest first. */
    List<StoredReview> reviewsOf(long changeId);

    /** Those of {@code entries} that this work still has, with words. */
    Set<DiscussionEntries.Entry> present(long workId, Set<DiscussionEntries.Entry> entries);
}
