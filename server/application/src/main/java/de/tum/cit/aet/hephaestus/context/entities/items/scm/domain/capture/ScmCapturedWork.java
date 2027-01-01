package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record ScmCapturedWork(
        long sourceId,
        long repositoryId,
        int number,
        @Nullable String url,
        String repositoryPath,
        String title,
        @Nullable String body,
        @Nullable String head,
        @Nullable String base,
        @Nullable String sourceBranch,
        @Nullable String targetBranch,
        @Nullable Long reviewSourceId,
        @Nullable Long reviewerUserId) {
    /** The limitation of a discussion without a recorded whole provider read. */
    public static final String DISCUSSION_NOT_READ_WHOLE = "DISCUSSION_NOT_READ_WHOLE";

    public static final String COMMENT_COUNT_UNKNOWN = "COMMENT_COUNT_UNKNOWN";
    public static final String COMMENTS_NOT_READ_WHOLE = "COMMENTS_NOT_READ_WHOLE";

    public ScmCapturedWork {
        if (sourceId <= 0 || repositoryId <= 0 || number <= 0 || repositoryPath.isBlank())
            throw new IllegalArgumentException("Invalid pinned SCM work");
    }

    public ScmCapturedWork withBase(@Nullable String base) {
        return new ScmCapturedWork(
                sourceId,
                repositoryId,
                number,
                url,
                repositoryPath,
                title,
                body,
                head,
                base,
                sourceBranch,
                targetBranch,
                reviewSourceId,
                reviewerUserId);
    }

    /** The work as stored now, with the submitted review when the item is one. */
    public static ScmCapturedWork of(StoredWork work, @Nullable StoredChange change, @Nullable StoredReview review) {
        return new ScmCapturedWork(
                work.id(),
                work.repository().id(),
                work.number(),
                work.url(),
                work.repository().path(),
                Objects.requireNonNull(work.title(), "Stored SCM work has no title"),
                work.body(),
                change == null ? null : change.head(),
                change == null ? null : change.base(),
                change == null ? null : change.sourceBranch(),
                change == null ? null : change.targetBranch(),
                review == null ? null : review.id(),
                review == null || review.author() == null
                        ? null
                        : review.author().getId());
    }
}
