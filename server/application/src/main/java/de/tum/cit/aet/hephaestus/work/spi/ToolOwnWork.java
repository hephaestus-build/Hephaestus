package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The developer's own issues and changes in one source-control tool, as Hephaestus reads them for a conversation. Each
 * read covers only repositories that the workspace monitors, on the server of the {@link Reader}, and work that is not
 * removed. Work of other people comes only from repositories whose feature the reader can use. Each tool decides
 * whether that also holds for the developer's own work: GitLab needs it, and GitHub does not.
 */
public interface ToolOwnWork extends ToolOwnWorkLists, ToolOwnWorkDetails {
    /** The tools that this bean answers for. Each tool has one bean. */
    Set<IntegrationKind> tools();

    /**
     * The developer on one server.
     *
     * @param kind the tool of the server; null when the developer has no active link there
     * @param userIds the developer's users on the server; empty when they have no active link there
     * @param grants the features the developer can use in each repository of an active connection to the server
     */
    record Reader(
            long providerId, @Nullable IntegrationKind kind, List<Long> userIds, Map<Source, Set<Feature>> grants) {
        public Reader {
            userIds = List.copyOf(userIds);
            grants = Map.copyOf(grants);
        }

        /** The repositories in which one connection lets the developer use all of {@code required}. */
        public Set<Long> repositories(Feature... required) {
            Set<Feature> all = Set.of(required);
            return grants.entrySet().stream()
                    .filter(entry -> entry.getValue().containsAll(all))
                    .map(entry -> entry.getKey().repositoryId())
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    record Person(@Nullable Long id, @Nullable String login, boolean bot) {}

    /**
     * An issue or a change.
     *
     * @param codeReadable whether the developer can read the revision, the checks and the files; false for an issue
     */
    record Work(
            long id,
            boolean change,
            int number,
            @Nullable String title,
            @Nullable String url,
            @Nullable Long repositoryId,
            @Nullable String repository,
            @Nullable String state,
            boolean draft,
            boolean merged,
            @Nullable Person author,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            boolean codeReadable) {
        public @Nullable Instant lastUpdated() {
            return updatedAt == null ? createdAt : updatedAt;
        }
    }

    /**
     * @param labels the sorted labels of an issue; empty for a change
     * @param additions null, like {@code deletions}, unless the code is readable and the tool gave the count
     * @param branch null unless the code is readable
     */
    record RecentWork(
            Work work,
            List<String> labels,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable String branch) {}

    /** The comments are those that the developer wrote on issues and changes, and {@code inline} those in the code. */
    record Activity(
            List<Work> changes,
            List<Work> issues,
            List<GivenReview> reviews,
            List<WrittenComment> comments,
            List<WrittenComment> inline,
            List<WrittenCommit> commits) {}

    record GivenReview(
            Work on,
            String state,
            @Nullable Instant submittedAt,
            @Nullable String url,
            @Nullable String body) {}

    /** @param path the file of a comment in the code */
    record WrittenComment(
            Work on,
            @Nullable String path,
            @Nullable Instant createdAt,
            @Nullable String url,
            @Nullable String body) {}

    record WrittenCommit(
            String repository,
            String sha,
            @Nullable String headline,
            @Nullable String url,
            @Nullable Instant authoredAt) {}

    record IssueLimits(int comments, int related, int closingChanges) {}

    /**
     * Each list has at most one row more than its limit, which says that the list was cut.
     *
     * @param comments the latest ones, newest first
     * @param discussionWhole whether these are all comments of the issue, if the list was not cut
     * @param subIssuesCompleted null when neither the tool nor the stored sub-issues give the count
     */
    record IssueDetail(
            Work work,
            @Nullable String stateReason,
            List<Person> assignees,
            List<String> labels,
            @Nullable String milestone,
            @Nullable Instant milestoneDueOn,
            @Nullable String body,
            @Nullable Integer commentsCount,
            List<Comment> comments,
            boolean discussionWhole,
            @Nullable Work parent,
            @Nullable Integer subIssuesTotal,
            @Nullable Integer subIssuesCompleted,
            List<Work> subIssues,
            List<Work> blockedBy,
            List<Work> blocking,
            List<Work> closingChanges) {}

    /**
     * What the tool says about a change and its merge. A null field is not known.
     *
     * @param discussionWhole whether the stored discussion is a whole read of the tool
     * @param merged null when the stored state does not tell it
     * @param commits null, like {@code changedFiles}, unless the tool gave the count
     */
    record Change(
            Work work,
            @Nullable String body,
            boolean discussionWhole,
            @Nullable Boolean merged,
            @Nullable Person mergedBy,
            @Nullable Instant writtenAt,
            @Nullable Boolean mergeable,
            @Nullable String mergeState,
            @Nullable String reviewDecision,
            @Nullable String baseRef,
            @Nullable String headRef,
            @Nullable String headSha,
            @Nullable String checks,
            @Nullable String checksSha,
            @Nullable Instant checksObservedAt,
            @Nullable Integer commits,
            @Nullable Integer changedFiles) {}

    record Review(
            @Nullable Person reviewer,
            String state,
            boolean dismissed,
            @Nullable Instant submittedAt,
            @Nullable String url,
            @Nullable String commit,
            @Nullable String body) {}

    /** @param body null when an erasure removed the words */
    record Comment(
            long nativeId,
            @Nullable Person author,
            @Nullable String body,
            @Nullable Instant createdAt,
            @Nullable String url) {}

    record CodeThread(
            long id,
            String state,
            @Nullable String resolvedBy,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable Boolean outdated) {}

    /** @param diffHunk the lines on which the comment was written */
    record ThreadComment(
            CodeThread thread, Comment comment, @Nullable String diffHunk) {}

    record ClosingIssue(Work work, @Nullable String body) {}

    /**
     * @param commits the oldest ones, at most one more than the limit
     * @param storedCommits how many commits of the change are stored
     * @param capturedCommits how many of those have their files stored
     * @param files the files of those commits, a commit at a time, at most one more than the limit
     */
    record ChangeContent(
            List<String> labels,
            List<AskedReviewer> reviewers,
            List<String> teams,
            @Nullable Instant reviewersObservedAt,
            List<WrittenCommit> commits,
            long storedCommits,
            long capturedCommits,
            List<ChangedFile> files) {}

    /** @param awaited whether the reviewer still owes a verdict */
    record AskedReviewer(
            String login, boolean awaited, @Nullable String state) {}

    record ChangedFile(String path, String changeType, int additions, int deletions) {}
}
