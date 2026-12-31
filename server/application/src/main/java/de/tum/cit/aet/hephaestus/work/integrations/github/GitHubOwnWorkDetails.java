package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.author;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ids;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.person;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkDetailRepository.ChangeRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkDetailRepository.IssueRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.AskedReviewer;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangedFile;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueDetail;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** One issue, or one pull request and its discussion, for the developer whose work it is. */
@Component
@RequiredArgsConstructor
class GitHubOwnWorkDetails {
    private final GitHubOwnWorkDetailRepository rows;

    Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        Long[] users = ids(reader.userIds());
        Long[] repositories = ids(reader.repositories(Feature.ISSUES));
        return rows.findIssue(workspaceId, reader.providerId(), users, repositories, issueId)
                .map(row -> detail(row, workspaceId, reader, users, repositories, limits));
    }

    private IssueDetail detail(
            IssueRow row, long workspaceId, Reader reader, Long[] users, Long[] repositories, IssueLimits limits) {
        long issueId = row.getId();
        long provider = reader.providerId();
        List<Comment> latest = rows.findIssueComments(issueId, limits.comments() + 1).stream()
                .map(GitHubOwnWorkRows::comment)
                .toList();
        Integer expected = row.getCommentsCount();
        Integer total = row.getSubIssuesTotal();
        Integer completed = row.getSubIssuesCompleted();
        // The stored children give the count only if none of them is missing.
        if (completed == null && total != null && row.getChildren() == total) completed = row.getChildrenClosed();
        int related = limits.related() + 1;
        return new IssueDetail(
                work(row),
                row.getStateReason(),
                rows.findAssignees(issueId).stream()
                        .map(assignee ->
                                new Person(assignee.getId(), assignee.getLogin(), "BOT".equals(assignee.getType())))
                        .toList(),
                row.getLabels(),
                row.getMilestone(),
                row.getDueOn(),
                row.getBody(),
                expected,
                latest,
                expected != null && expected <= latest.size(),
                rows.findParent(workspaceId, provider, users, repositories, issueId)
                        .map(GitHubOwnWorkRows::work)
                        .orElse(null),
                total,
                completed,
                works(rows.findSubIssues(workspaceId, provider, users, repositories, issueId, related)),
                works(rows.findBlockers(workspaceId, provider, users, repositories, issueId, related)),
                works(rows.findBlocked(workspaceId, provider, users, repositories, issueId, related)),
                works(rows.findClosingChanges(
                        workspaceId,
                        provider,
                        users,
                        ids(reader.repositories(Feature.CHANGES)),
                        issueId,
                        limits.closingChanges() + 1)));
    }

    private static List<Work> works(List<WorkRow> rows) {
        return rows.stream().map(GitHubOwnWorkRows::work).toList();
    }

    List<Change> openChanges(long workspaceId, Reader reader, int limit) {
        return rows.findOpenChanges(workspaceId, reader.providerId(), ids(reader.userIds()), limit).stream()
                .map(GitHubOwnWorkDetails::change)
                .toList();
    }

    Optional<Change> change(long workspaceId, Reader reader, long changeId) {
        return rows.findChange(workspaceId, reader.providerId(), ids(reader.userIds()), changeId)
                .map(GitHubOwnWorkDetails::change);
    }

    private static Change change(ChangeRow row) {
        Work work = work(row);
        String head = row.getHeadSha();
        return new Change(
                work,
                row.getBody(),
                Boolean.TRUE.equals(row.getDiscussionReadWhole()),
                // A comment can store a closed pull request. Its payload has no head and does not tell of a merge.
                (work.merged() || "OPEN".equals(work.state()) || head != null) ? work.merged() : null,
                person(row.getMergerId(), row.getMerger(), row.getMergerType()),
                row.getLastSyncAt(),
                row.getMergeable(),
                row.getMergeStateStatus(),
                row.getReviewDecision(),
                row.getBaseRefName(),
                row.getHeadRefName(),
                head,
                row.getChecksState(),
                row.getChecksSha(),
                row.getChecksObservedAt(),
                row.getCounted() ? row.getCommits() : null,
                row.getCounted() ? row.getChangedFiles() : null);
    }

    List<Review> reviews(long changeId, int limit) {
        return rows.findReviews(changeId, limit).stream()
                .map(row -> new Review(
                        author(row),
                        row.getState(),
                        Boolean.TRUE.equals(row.getIsDismissed()),
                        row.getSubmittedAt(),
                        row.getHtmlUrl(),
                        row.getCommitId(),
                        row.getBody()))
                .toList();
    }

    List<Comment> comments(long changeId, int page, int size) {
        return rows.findChangeComments(changeId, size, (long) page * size).stream()
                .map(GitHubOwnWorkRows::comment)
                .toList();
    }

    List<ThreadComment> threadComments(long changeId, int page, int size) {
        return rows.findThreadComments(changeId, size, (long) page * size).stream()
                .map(row -> new ThreadComment(
                        new CodeThread(
                                row.getThreadId(),
                                row.getState(),
                                row.getResolver(),
                                row.getPath(),
                                row.getLine(),
                                row.getOutdated()),
                        GitHubOwnWorkRows.comment(row),
                        row.getDiffHunk()))
                .toList();
    }

    List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        return rows
                .findClosingIssues(
                        workspaceId,
                        reader.providerId(),
                        ids(reader.userIds()),
                        ids(reader.repositories(Feature.ISSUES)),
                        changeId,
                        limit)
                .stream()
                .map(row -> new ClosingIssue(work(row), row.getBody()))
                .toList();
    }

    ChangeContent content(long changeId, int commitLimit, int fileLimit) {
        var commits = rows.findCommits(changeId, commitLimit + 1).stream()
                .map(GitHubOwnWorkRows::commit)
                .toList();
        var files = rows.findFiles(changeId, fileLimit + 1).stream()
                .map(file -> new ChangedFile(
                        file.getFilename(), file.getChangeType(), file.getAdditions(), file.getDeletions()))
                .toList();
        var content = rows.findContent(changeId).orElseThrow();
        return new ChangeContent(
                content.getLabels(),
                rows.findRequestedReviewers(changeId).stream()
                        .map(login -> new AskedReviewer(login, true, null))
                        .toList(),
                content.getTeams(),
                content.getReviewersObservedAt(),
                commits,
                content.getStored(),
                content.getCaptured(),
                content.getCaptured() == 0 ? List.of() : files);
    }
}
