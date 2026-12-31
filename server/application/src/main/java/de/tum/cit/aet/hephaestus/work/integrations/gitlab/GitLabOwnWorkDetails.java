package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.author;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.code;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ids;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.person;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkDetailRepository.ChangeRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkDetailRepository.IssueRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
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
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** One issue, or one merge request and its discussion, for the developer whose work it is. */
@Component
@RequiredArgsConstructor
class GitLabOwnWorkDetails {
    private final GitLabOwnWorkDetailRepository rows;

    Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        Long[] users = ids(reader.userIds());
        Long[] projects = ids(reader.repositories(Feature.ISSUES));
        return rows.findIssue(workspaceId, reader.providerId(), users, projects, issueId)
                .map(row -> detail(row, workspaceId, reader, users, projects, limits));
    }

    private IssueDetail detail(
            IssueRow row, long workspaceId, Reader reader, Long[] users, Long[] projects, IssueLimits limits) {
        long issueId = row.getId();
        long provider = reader.providerId();
        List<Comment> latest = rows.findIssueNotes(issueId, limits.comments() + 1).stream()
                .map(GitLabOwnWorkRows::comment)
                .toList();
        Integer expected = row.getUserNotesCount();
        Integer total = row.getChildItemsTotal();
        Integer closed = row.getChildItemsClosed();
        // The stored children give the count only if none of them is missing.
        if (closed == null && total != null && row.getChildren() == total) closed = row.getChildrenClosed();
        int related = limits.related() + 1;
        Set<Long> code = code(reader);
        return new IssueDetail(
                GitLabOwnWorkRows.issue(row),
                closeReason(row),
                rows.findAssignees(issueId).stream()
                        .map(assignee ->
                                new Person(assignee.getId(), assignee.getLogin(), "BOT".equals(assignee.getType())))
                        .toList(),
                row.getLabels(),
                row.getMilestone(),
                row.getDueOn(),
                row.getDescription(),
                expected,
                latest,
                expected != null && expected <= latest.size() && "NONE".equals(row.getDiscussionsUnstoredNotes()),
                rows.findParent(workspaceId, provider, users, projects, issueId)
                        .map(GitLabOwnWorkRows::issue)
                        .orElse(null),
                total,
                closed,
                issues(rows.findChildren(workspaceId, provider, users, projects, issueId, related)),
                issues(rows.findBlockers(workspaceId, provider, users, projects, issueId, related)),
                issues(rows.findBlocked(workspaceId, provider, users, projects, issueId, related)),
                rows
                        .findClosingChanges(
                                workspaceId,
                                provider,
                                users,
                                ids(reader.repositories(Feature.CHANGES)),
                                issueId,
                                limits.closingChanges() + 1)
                        .stream()
                        .map(change -> work(change, code))
                        .toList());
    }

    private static @Nullable String closeReason(IssueRow row) {
        if (!"closed".equals(row.getState())) return null;
        return Boolean.TRUE.equals(row.getClosedAsDuplicate()) ? "DUPLICATE" : "COMPLETED";
    }

    private static List<Work> issues(List<WorkRow> rows) {
        return rows.stream().map(GitLabOwnWorkRows::issue).toList();
    }

    List<Change> openChanges(long workspaceId, Reader reader, int limit) {
        Set<Long> code = code(reader);
        return rows.findOpenChanges(workspaceId, reader.providerId(), ids(reader.userIds()), ids(code), limit).stream()
                .map(row -> change(row, code))
                .toList();
    }

    Optional<Change> change(long workspaceId, Reader reader, long changeId) {
        Set<Long> code = code(reader);
        return rows.findChange(workspaceId, reader.providerId(), ids(reader.userIds()), ids(code), changeId)
                .map(row -> change(row, code));
    }

    private static Change change(ChangeRow row, Set<Long> code) {
        Work work = work(row, code);
        String status = row.getDetailedMergeStatus();
        String head = row.getHeadSha();
        String pipeline = row.getHeadPipelineSha();
        var decision = GitLabGeneralWords.reviewDecision(
                status, Boolean.TRUE.equals(row.getChangesRequested()), row.getApproved());
        var checks = GitLabGeneralWords.checks(pipeline, row.getHeadPipelineStatus());
        return new Change(
                work,
                row.getDescription(),
                Boolean.TRUE.equals(row.getDiscussionsReadWhole()) && "NONE".equals(row.getDiscussionsUnstoredNotes()),
                (work.merged() || "OPEN".equals(work.state()) || head != null) ? work.merged() : null,
                person(row.getMergerId(), row.getMerger(), row.getMergerType()),
                row.getLastSyncAt(),
                GitLabGeneralWords.mergeable(status),
                GitLabGeneralWords.mergeState(status),
                decision == null ? null : decision.name(),
                row.getTargetBranch(),
                row.getSourceBranch(),
                head,
                checks == null ? null : checks.name(),
                pipeline,
                row.getHeadPipelineObservedAt(),
                row.getCommits(),
                row.getChangedFiles());
    }

    List<Review> reviews(long changeId, int limit) {
        return rows.findReviews(changeId, limit).stream()
                .map(row -> new Review(
                        author(row),
                        row.getVerdict(),
                        row.getDismissed(),
                        row.getReviewedAt(),
                        row.getUrl(),
                        row.getCommitSha(),
                        null))
                .toList();
    }

    List<Comment> comments(long changeId, int page, int size) {
        return rows.findChangeNotes(changeId, size, (long) page * size).stream()
                .map(GitLabOwnWorkRows::comment)
                .toList();
    }

    List<ThreadComment> threadComments(long changeId, int page, int size) {
        return rows.findThreadNotes(changeId, size, (long) page * size).stream()
                .map(row -> {
                    Integer before = row.getOldLine();
                    Integer after = row.getNewLine();
                    Integer line = after == null ? before : after;
                    return new ThreadComment(
                            new CodeThread(
                                    row.getThreadId(),
                                    row.getResolved() ? "RESOLVED" : "UNRESOLVED",
                                    row.getResolver(),
                                    row.getPath(),
                                    line,
                                    // GitLab gives a position without a line once the line is no longer in the changes.
                                    line == null),
                            GitLabOwnWorkRows.comment(row),
                            line == null ? null : lines(before, after));
                })
                .toList();
    }

    /** GitLab gives no text of the changes with a note, only the line. */
    private static String lines(@Nullable Integer before, @Nullable Integer after) {
        return "@@ -%d,1 +%d,1 @@".formatted(before == null ? 0 : before, after == null ? 0 : after);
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
                .map(row -> new ClosingIssue(GitLabOwnWorkRows.issue(row), row.getDescription()))
                .toList();
    }

    ChangeContent content(long changeId, int commitLimit, int fileLimit) {
        var commits = rows.findCommits(changeId, commitLimit + 1).stream()
                .map(GitLabOwnWorkRows::commit)
                .toList();
        var files = rows.findFiles(changeId, fileLimit + 1).stream()
                .map(file -> new ChangedFile(
                        file.getFilename(), file.getChangeType(), file.getAdditions(), file.getDeletions()))
                .toList();
        var content = rows.findContent(changeId).orElseThrow();
        return new ChangeContent(
                content.getLabels(),
                rows.findReviewers(changeId).stream()
                        .map(row -> new AskedReviewer(row.getLogin(), row.getAwaited(), row.getState()))
                        .toList(),
                List.of(),
                content.getReviewersObservedAt(),
                commits,
                content.getStored(),
                content.getCaptured(),
                content.getCaptured() == 0 ? List.of() : files);
    }
}
