package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Who has a role on the issues and changes that one source-control tool stores. The id of an issue, a change or a review
 * is unique over all tools, so a tool has no answer for an id of another tool. A change is a pull request or a merge
 * request. The rows are shared by all workspaces: the caller decides which of them a workspace reads.
 */
public interface ToolWorkPeople {
    /** Where a person is named. */
    enum Part {
        AUTHOR,
        COMMENT,
        DIFF_COMMENT,
        REVIEW,
        /** Who resolved a thread of a review. */
        THREAD,
        /** Who wrote a commit of the change, as its author or a co-author. */
        COMMIT_AUTHOR,
        COMMITTER,
        /** Who merged or closed it, who is assigned, who is asked for a review, and who asked them. */
        OTHER
    }

    record Role(long itemId, long userId, PersonIdentity person) {}

    /** Where an issue or a change is, and whether an erasure took its author off it. */
    record StoredWork(
            long id,
            boolean change,
            boolean authorErased,
            @Nullable Place repository) {}

    /** The {@code tool} and the {@code serverUrl} are those of the provider. */
    record Place(long repositoryId, long serverId, long nativeId, String tool, String serverUrl) {}

    /** A submitted review. An erased author is the author of the review or of its change. */
    record StoredReview(
            long id,
            long changeId,
            boolean authorErased,
            @Nullable PersonIdentity author) {}

    /** Each person once for each item. */
    List<Role> roles(Collection<Long> itemIds, Set<Part> parts);

    /** The issues and changes that name one of these users in any part. */
    List<Long> itemsNaming(Collection<Long> userIds);

    List<StoredWork> stored(Collection<Long> itemIds);

    List<StoredReview> reviews(Collection<Long> reviewIds);

    List<Long> reviewsOf(Collection<Long> changeIds);

    /** The changes with a commit that a user wrote or co-wrote. */
    List<Long> changesWrittenBy(Collection<Long> userIds);

    /** Those of the changes with a commit that an erasure took the author's text off. */
    List<Long> changesWithErasedCommitAuthor(Collection<Long> changeIds);

    /** Those of the changes with a commit that fulfils {@link #UNLINKED_COMMIT}. */
    List<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds);

    /** A missing primary author or an author without a current account prevents attribution. */
    String UNLINKED_COMMIT = """
            (c.text_erased OR NOT EXISTS (
                SELECT FROM git.commit_actor ca WHERE ca.commit_id=c.id AND ca.role='AUTHOR')
            OR EXISTS (
                SELECT FROM git.commit_actor ca
                LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
                WHERE ca.commit_id=c.id AND ca.role<>'COMMITTER' AND l.user_id IS NULL))
            """;
}
