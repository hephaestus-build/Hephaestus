package de.tum.cit.aet.hephaestus.context.entities.items.scm.events;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.Commit;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Capture state at publication so asynchronous subscribers cannot encounter lazy entity associations. */
public final class ScmEventPayload {

    private ScmEventPayload() {}

    public record IssueData(
            @NonNull Long id,
            int number,
            @NonNull String title,
            @Nullable String body,
            StoredWork.@NonNull State state,
            @Nullable String stateReason,
            @Nullable String htmlUrl,
            @NonNull RepositoryRef repository,
            @Nullable Long authorId,
            @Nullable String issueType,
            @Nullable String milestone,
            @NonNull List<String> labels,
            @NonNull List<Long> assigneeIds,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant closedAt) {}

    public record PullRequestData(
            @NonNull Long id,
            int number,
            @NonNull String title,
            @Nullable String body,
            StoredWork.@NonNull State state,
            boolean isDraft,
            boolean isMerged,
            int additions,
            int deletions,
            int changedFiles,
            @Nullable String htmlUrl,
            @NonNull RepositoryRef repository,
            @Nullable Long authorId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            @Nullable Long mergedById,
            @Nullable String headRefOid) {}

    public record LabelData(
            @NonNull Long id,
            @NonNull String name,
            @NonNull String color,
            @Nullable String description) {}

    public record CommentData(
            @NonNull Long id,
            @Nullable String body,
            @Nullable String htmlUrl,
            @Nullable Long authorId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Long issueId,
            @Nullable Long repositoryId) {}

    public record ReviewData(
            @NonNull Long id,
            @Nullable String body,
            StoredReview.@NonNull State state,
            boolean isDismissed,
            @Nullable String htmlUrl,
            @Nullable Long authorId,
            boolean humanAuthor,
            @NonNull Long pullRequestId,
            @Nullable Instant submittedAt,
            @Nullable Instant updatedAt,
            @Nullable Long repositoryId) {}

    public record ReviewCommentData(
            @NonNull Long id,
            @Nullable String body,
            @NonNull String path,
            int line,
            @Nullable String htmlUrl,
            @Nullable Long reviewId,
            @Nullable Long authorId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Long pullRequestId,
            @Nullable Long repositoryId) {}

    public record ReviewThreadData(
            @NonNull Long id,
            boolean resolved,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable Instant resolvedAt,
            @NonNull Long pullRequestId) {}

    public record CommitData(
            @NonNull Long id,
            @NonNull String sha,
            @NonNull String message,
            @NonNull Instant authoredAt,
            int additions,
            int deletions,
            int changedFiles,
            @Nullable String htmlUrl,
            @Nullable Long authorId,
            @Nullable Long committerId,
            @NonNull Long repositoryId) {
        public static CommitData from(Commit commit) {
            return new CommitData(
                    commit.getId(),
                    commit.getSha(),
                    commit.getMessage(),
                    commit.getAuthoredAt(),
                    commit.getAdditions(),
                    commit.getDeletions(),
                    commit.getChangedFiles(),
                    commit.getHtmlUrl(),
                    commit.getAuthor() != null ? commit.getAuthor().getId() : null,
                    commit.getCommitter() != null ? commit.getCommitter().getId() : null,
                    commit.getRepositoryId());
        }
    }
}
