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

    /**
     * The changes with a commit that one of these users wrote: as its author or a co-author, or as its committer when
     * nobody is linked as the author and both roles have the same email. The erasure takes that author off the commit
     * too, so this condition follows the trigger function {@code git_commit_keeps_erased}.
     */
    List<Long> changesWrittenBy(Collection<Long> userIds);

    /** Those of the changes with a commit that an erasure took the author's text off. */
    List<Long> changesWithErasedCommitAuthor(Collection<Long> changeIds);

    /** Those of the changes with a commit that fulfils {@link #UNLINKED_COMMIT}. */
    List<Long> changesWithUnlinkedCommitAuthor(Collection<Long> changeIds);

    /**
     * The condition of a commit {@code c} with an author or a co-author whom no link names. The erasure of a co-author
     * deletes their row and leaves only the mark.
     */
    String UNLINKED_COMMIT = """
            NOT (c.author_id IS NOT NULL AND NOT c.authored_text_erased AND NOT EXISTS (
                SELECT 1 FROM commit_contributor p
                WHERE p.commit_id = c.id AND p.user_id IS NULL AND p.role <> 'COMMITTER'))
            """;
}
