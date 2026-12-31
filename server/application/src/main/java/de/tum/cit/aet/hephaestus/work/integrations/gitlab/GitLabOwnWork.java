package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.code;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ids;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRepository.Latest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRepository.Weeks;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.AssignedIssue;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.RequestedReview;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The developer's own GitLab work. Every read needs the feature of the project, also for the work of the author. */
@Component
@RequiredArgsConstructor
class GitLabOwnWork implements ToolOwnWork {
    private final GitLabOwnWorkRepository rows;
    private final GitLabOwnWorkDetails details;

    @Override
    public Set<IntegrationKind> tools() {
        return Set.of(IntegrationKind.GITLAB);
    }

    @Override
    public ConversationUserCounts counts(
            long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        Long[] users = ids(reader.userIds());
        long issues =
                rows.countOpenIssues(workspaceId, reader.providerId(), users, ids(reader.repositories(Feature.ISSUES)));
        var changes = rows.countChanges(
                workspaceId,
                reader.providerId(),
                users,
                ids(reader.repositories(Feature.CHANGES)),
                new Weeks(twoWeeksAgo, weekAgo, now));
        return new ConversationUserCounts(
                changes.getOpen(),
                changes.getMerged(),
                changes.getMergedBefore(),
                issues,
                changes.getGiven(),
                changes.getGivenBefore(),
                changes.getReceived(),
                changes.getPending(),
                changes.getUnresolved());
    }

    @Override
    public List<AssignedIssue> assignedOpenIssues(long workspaceId, Reader reader) {
        return rows
                .findAssignedIssues(
                        workspaceId,
                        reader.providerId(),
                        ids(reader.userIds()),
                        ids(reader.repositories(Feature.ISSUES)))
                .stream()
                .map(row -> new AssignedIssue(
                        row.getId(),
                        row.getIid(),
                        row.getTitle(),
                        row.getWebUrl(),
                        row.getProject(),
                        row.getMilestone(),
                        row.getDueOn(),
                        row.getCreatedAt(),
                        row.getUpdatedAt(),
                        row.getLabels()))
                .toList();
    }

    @Override
    public List<RequestedReview> pendingReviewRequests(long workspaceId, Reader reader) {
        return rows
                .findRequestedReviews(
                        workspaceId,
                        reader.providerId(),
                        ids(reader.userIds()),
                        ids(reader.repositories(Feature.CHANGES)))
                .stream()
                .map(row -> new RequestedReview(
                        row.getId(),
                        row.getIid(),
                        row.getTitle(),
                        row.getWebUrl(),
                        row.getAuthor(),
                        row.getProject(),
                        row.getCreatedAt()))
                .toList();
    }

    @Override
    public List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit) {
        Set<Long> code = code(reader);
        return rows
                .findRecentChanges(
                        workspaceId,
                        reader.providerId(),
                        ids(reader.userIds()),
                        ids(reader.repositories(Feature.CHANGES)),
                        limit)
                .stream()
                .map(row -> {
                    Work work = work(row, code);
                    boolean readable = work.codeReadable();
                    return new RecentWork(
                            work,
                            List.of(),
                            readable ? row.getAdditions() : null,
                            readable ? row.getDeletions() : null,
                            readable ? row.getSourceBranch() : null);
                })
                .toList();
    }

    @Override
    public List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit) {
        return rows
                .findRecentIssues(
                        workspaceId,
                        reader.providerId(),
                        ids(reader.userIds()),
                        ids(reader.repositories(Feature.ISSUES)),
                        limit)
                .stream()
                .map(row -> new RecentWork(GitLabOwnWorkRows.issue(row), row.getLabels(), null, null, null))
                .toList();
    }

    @Override
    public Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit) {
        long provider = reader.providerId();
        Long[] users = ids(reader.userIds());
        Long[] changes = ids(reader.repositories(Feature.CHANGES));
        Long[] issues = ids(reader.repositories(Feature.ISSUES));
        Set<Long> code = code(reader);
        var latest = new Latest(since, rowLimit);
        return new Activity(
                rows.findActiveChanges(workspaceId, provider, users, changes, since, workLimit).stream()
                        .map(row -> work(row, code))
                        .toList(),
                rows.findActiveIssues(workspaceId, provider, users, issues, since, workLimit).stream()
                        .map(GitLabOwnWorkRows::issue)
                        .toList(),
                rows.findGivenReviews(workspaceId, provider, users, changes, since, rowLimit).stream()
                        .map(row -> new GivenReview(
                                work(row, code), row.getVerdict(), row.getReviewedAt(), row.getReviewUrl(), null))
                        .toList(),
                rows.findWrittenNotes(workspaceId, provider, users, changes, issues, latest).stream()
                        .map(row -> new WrittenComment(
                                work(row, code), null, row.getNoteAt(), row.getNoteUrl(), row.getBody()))
                        .toList(),
                rows.findCodeNotes(workspaceId, provider, users, ids(code), latest).stream()
                        .map(row -> new WrittenComment(
                                work(row, code), row.getPath(), row.getNoteAt(), row.getNoteUrl(), row.getBody()))
                        .toList(),
                rows
                        .findCommits(
                                workspaceId, provider, users, ids(reader.repositories(Feature.FILES)), since, rowLimit)
                        .stream()
                        .map(GitLabOwnWorkRows::commit)
                        .toList());
    }

    @Override
    public Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        return details.issue(workspaceId, reader, issueId, limits);
    }

    @Override
    public List<Change> openChanges(long workspaceId, Reader reader, int limit) {
        return details.openChanges(workspaceId, reader, limit);
    }

    @Override
    public Optional<Change> change(long workspaceId, Reader reader, long changeId) {
        return details.change(workspaceId, reader, changeId);
    }

    @Override
    public List<Review> latestReviews(Reader reader, long changeId, int limit) {
        return details.reviews(changeId, limit);
    }

    @Override
    public List<Comment> comments(long changeId, int page, int size) {
        return details.comments(changeId, page, size);
    }

    @Override
    public List<ThreadComment> threadComments(Reader reader, long changeId, int page, int size) {
        return details.threadComments(changeId, page, size);
    }

    @Override
    public List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        return details.closingIssues(workspaceId, reader, changeId, limit);
    }

    @Override
    public ChangeContent content(long workspaceId, Reader reader, long changeId, int commitLimit, int fileLimit) {
        return details.content(changeId, commitLimit, fileLimit);
    }
}
