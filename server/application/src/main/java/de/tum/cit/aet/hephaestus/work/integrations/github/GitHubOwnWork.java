package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ids;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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

/**
 * The developer's own GitHub work. The authors see their own work in each repository that the workspace monitors. Work of
 * other people needs the feature of the repository.
 */
@Component
@RequiredArgsConstructor
class GitHubOwnWork implements ToolOwnWork {
    private final GitHubOwnWorkRepository rows;
    private final GitHubOwnWorkDetails details;

    @Override
    public Set<IntegrationKind> tools() {
        return Set.of(IntegrationKind.GITHUB);
    }

    @Override
    public ConversationUserCounts counts(
            long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        Long[] users = ids(reader.userIds());
        long issues = rows.countOpenIssues(workspaceId, reader.providerId(), users);
        var changes = rows.countChanges(
                workspaceId,
                reader.providerId(),
                users,
                ids(reader.repositories(Feature.CHANGES)),
                twoWeeksAgo,
                weekAgo,
                now);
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
                        row.getNumber(),
                        row.getTitle(),
                        row.getHtmlUrl(),
                        row.getRepository(),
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
                        row.getNumber(),
                        row.getTitle(),
                        row.getHtmlUrl(),
                        row.getAuthor(),
                        row.getRepository(),
                        row.getCreatedAt()))
                .toList();
    }

    @Override
    public List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit) {
        return rows.findRecentChanges(workspaceId, reader.providerId(), ids(reader.userIds()), limit).stream()
                .map(row -> new RecentWork(
                        work(row),
                        List.of(),
                        row.getCounted() ? row.getAdditions() : null,
                        row.getCounted() ? row.getDeletions() : null,
                        row.getHeadRefName()))
                .toList();
    }

    @Override
    public List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit) {
        return rows.findRecentIssues(workspaceId, reader.providerId(), ids(reader.userIds()), limit).stream()
                .map(row -> new RecentWork(work(row), row.getLabels(), null, null, null))
                .toList();
    }

    @Override
    public Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit) {
        long provider = reader.providerId();
        Long[] users = ids(reader.userIds());
        Long[] changes = ids(reader.repositories(Feature.CHANGES));
        return new Activity(
                rows.findActiveChanges(workspaceId, provider, users, since, workLimit).stream()
                        .map(GitHubOwnWorkRows::work)
                        .toList(),
                rows.findActiveIssues(workspaceId, provider, users, since, workLimit).stream()
                        .map(GitHubOwnWorkRows::work)
                        .toList(),
                rows.findGivenReviews(workspaceId, provider, users, changes, since, rowLimit).stream()
                        .map(row -> new GivenReview(
                                work(row), row.getVerdict(), row.getSubmittedAt(), row.getReviewUrl(), row.getBody()))
                        .toList(),
                rows
                        .findWrittenComments(
                                workspaceId,
                                provider,
                                users,
                                changes,
                                ids(reader.repositories(Feature.ISSUES)),
                                since,
                                rowLimit)
                        .stream()
                        .map(row -> new WrittenComment(
                                work(row), null, row.getCommentAt(), row.getCommentUrl(), row.getBody()))
                        .toList(),
                rows
                        .findCodeComments(
                                workspaceId,
                                provider,
                                users,
                                ids(reader.repositories(Feature.CHANGES, Feature.FILES)),
                                since,
                                rowLimit)
                        .stream()
                        .map(row -> new WrittenComment(
                                work(row), row.getPath(), row.getCommentAt(), row.getCommentUrl(), row.getBody()))
                        .toList(),
                rows.findCommits(workspaceId, provider, users, since, rowLimit).stream()
                        .map(GitHubOwnWorkRows::commit)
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
