package de.tum.cit.aet.hephaestus.work.scm.context;

import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.asked;
import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.commits;
import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.labels;
import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.person;
import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.work;
import static de.tum.cit.aet.hephaestus.work.scm.context.SharedToolWorkRows.works;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository.Scope;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository.Weeks;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.AssignedIssue;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.RequestedReview;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * The tools that still store their work in the shared tables. A tool with its own tables leaves {@link #tools}, and the
 * last one removes this class.
 */
@Component
@RequiredArgsConstructor
class SharedToolOwnWork implements ToolOwnWork {
    private final ConversationContextQueryRepository queries;
    private final IssueRepository issues;
    private final IssueCommentRepository comments;
    private final PullRequestReviewRepository reviews;

    @Override
    public Set<IntegrationKind> tools() {
        return Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
    }

    @Override
    public ConversationUserCounts counts(
            long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        Scope scope = Scope.of(reader);
        return queries.fetchUserCounts(workspaceId, scope, scope.gitLab(), new Weeks(twoWeeksAgo, weekAgo, now));
    }

    @Override
    public List<AssignedIssue> assignedOpenIssues(long workspaceId, Reader reader) {
        return queries.findAssignedOpenIssues(workspaceId, Scope.of(reader)).stream()
                .map(SharedToolWorkRows::assigned)
                .toList();
    }

    @Override
    public List<RequestedReview> pendingReviewRequests(long workspaceId, Reader reader) {
        Scope scope = Scope.of(reader);
        return queries.findPendingReviewRequestPrs(workspaceId, scope, scope.gitLab());
    }

    @Override
    public List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit) {
        Scope scope = Scope.of(reader);
        return queries.findRecentAuthoredPullRequests(workspaceId, scope, PageRequest.of(0, limit)).stream()
                .map(pull -> {
                    Work work = work(pull, scope);
                    boolean counted = work.codeReadable() && pull.countsKnown();
                    return new RecentWork(
                            work,
                            List.of(),
                            counted ? pull.getAdditions() : null,
                            counted ? pull.getDeletions() : null,
                            work.codeReadable() ? pull.getHeadRefName() : null);
                })
                .toList();
    }

    @Override
    public List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit) {
        Scope scope = Scope.of(reader);
        return queries.findRecentAuthoredIssues(workspaceId, scope, PageRequest.of(0, limit)).stream()
                .map(issue -> new RecentWork(work(issue, scope), labels(issue), null, null, null))
                .toList();
    }

    @Override
    public Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit) {
        Scope scope = Scope.of(reader);
        PageRequest works = PageRequest.of(0, workLimit);
        PageRequest rows = PageRequest.of(0, rowLimit);
        return new Activity(
                works(queries.findAuthoredPullRequestsActiveSince(workspaceId, scope, since, works), scope),
                works(queries.findAuthoredIssuesActiveSince(workspaceId, scope, since, works), scope),
                queries.findReviewsGivenSince(workspaceId, scope, since, rows).stream()
                        .map(review -> new GivenReview(
                                work(Objects.requireNonNull(review.getPullRequest()), scope),
                                review.getState().name(),
                                review.getSubmittedAt(),
                                review.getHtmlUrl(),
                                review.getBody()))
                        .toList(),
                queries.findCommentsWrittenSince(workspaceId, scope, since, rows).stream()
                        .map(comment -> new WrittenComment(
                                work(Objects.requireNonNull(comment.getIssue()), scope),
                                null,
                                comment.getCreatedAt(),
                                comment.getHtmlUrl(),
                                comment.getBody()))
                        .toList(),
                queries.findInlineCommentsWrittenSince(workspaceId, scope, since, rows).stream()
                        .map(comment -> new WrittenComment(
                                work(Objects.requireNonNull(comment.getPullRequest()), scope),
                                comment.getPath(),
                                comment.getCreatedAt(),
                                comment.getHtmlUrl(),
                                comment.getBody()))
                        .toList(),
                commits(queries.findCommitsAuthoredSince(workspaceId, scope, since, rows)));
    }

    @Override
    public Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        Scope scope = Scope.of(reader);
        return queries.findOwnIssueOnInstance(workspaceId, scope, issueId).stream()
                .findFirst()
                .map(issue -> detail(workspaceId, reader.kind(), scope, issue, limits));
    }

    private IssueDetail detail(
            long workspaceId, @Nullable IntegrationKind kind, Scope scope, Issue issue, IssueLimits limits) {
        Milestone milestone = issue.getMilestone();
        List<IssueComment> latest =
                comments.findRecentByIssueIdWithAuthor(issue.getId(), PageRequest.of(0, limits.comments() + 1));
        Integer expected = issue.getCommentsCount();
        Issue.StateReason reason = issue.getStateReason();
        PageRequest related = PageRequest.of(0, limits.related() + 1);
        return new IssueDetail(
                work(issue, scope),
                reason == null ? null : reason.name(),
                issue.getAssignees().stream()
                        .sorted(Comparator.comparing(User::getLogin))
                        .map(SharedToolWorkRows::known)
                        .toList(),
                labels(issue),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getDueOn(),
                issue.getBody(),
                expected,
                latest.stream().map(SharedToolWorkRows::comment).toList(),
                ScmDiscussionSource.limitation(
                                kind, expected != null && expected <= latest.size(), issue.getDiscussionUnstoredNotes())
                        == null,
                queries.findParentInScope(workspaceId, scope, issue.getId(), related).stream()
                        .findFirst()
                        .map(parent -> work(parent, scope))
                        .orElse(null),
                issue.getSubIssuesTotal(),
                subIssuesCompleted(issue),
                works(queries.findSubIssuesInScope(workspaceId, scope, issue.getId(), related), scope),
                works(queries.findBlockersInScope(workspaceId, scope, issue.getId(), related), scope),
                works(queries.findBlockedInScope(workspaceId, scope, issue.getId(), related), scope),
                works(
                        queries.findPullRequestsClosingIssue(
                                workspaceId, scope, issue.getId(), PageRequest.of(0, limits.closingChanges() + 1)),
                        scope));
    }

    private @Nullable Integer subIssuesCompleted(Issue issue) {
        Integer total = issue.getSubIssuesTotal();
        if (issue.getSubIssuesCompleted() != null || total == null) return issue.getSubIssuesCompleted();
        // The stored children give the count only if none of them is missing.
        var children = issues.countChildrenByParentIssueId(issue.getId(), Issue.State.CLOSED);
        return children.getTotal() == total ? Math.toIntExact(children.getCompleted()) : null;
    }

    @Override
    public List<Change> openChanges(long workspaceId, Reader reader, int limit) {
        Scope scope = Scope.of(reader);
        return queries.findOpenAuthoredPullRequestsOnInstance(workspaceId, scope, PageRequest.of(0, limit)).stream()
                .map(pull -> SharedToolWorkRows.change(pull, reader.kind(), scope))
                .toList();
    }

    @Override
    public Optional<Change> change(long workspaceId, Reader reader, long changeId) {
        Scope scope = Scope.of(reader);
        return queries.findAuthoredPullRequestOnInstance(workspaceId, scope, changeId).stream()
                .findFirst()
                .map(pull -> SharedToolWorkRows.change(pull, reader.kind(), scope));
    }

    /** A standing GitLab approval comes before the review history: this order is not the order of the approvals. */
    @Override
    public List<Review> latestReviews(Reader reader, long changeId, int limit) {
        return reviews
                .findRecentByPullRequestIdWithAuthor(
                        changeId, gitLab(reader), Set.of(PullRequestReview.State.PENDING), PageRequest.of(0, limit))
                .stream()
                .map(review -> new Review(
                        person(review.getAuthor()),
                        review.getState().name(),
                        review.isDismissed(),
                        review.getSubmittedAt(),
                        review.getHtmlUrl(),
                        review.getCommitId(),
                        review.getBody()))
                .toList();
    }

    @Override
    public List<Comment> comments(long changeId, int page, int size) {
        return comments.findRecentByIssueIdWithAuthor(changeId, PageRequest.of(page, size)).stream()
                .map(SharedToolWorkRows::comment)
                .toList();
    }

    @Override
    public List<ThreadComment> threadComments(Reader reader, long changeId, int page, int size) {
        return queries
                .findThreadCommentsUnresolvedFirst(changeId, Scope.of(reader), PageRequest.of(page, size))
                .stream()
                .map(SharedToolWorkRows::threadComment)
                .toList();
    }

    @Override
    public List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        Scope scope = Scope.of(reader);
        return queries
                .findClosingIssuesOfAuthoredPullRequest(workspaceId, scope, changeId, PageRequest.of(0, limit))
                .stream()
                .map(issue -> new ClosingIssue(work(issue, scope), issue.getBody()))
                .toList();
    }

    @Override
    public ChangeContent content(long workspaceId, Reader reader, long changeId, int commitLimit, int fileLimit) {
        PullRequest pull = queries.findAuthoredPullRequestOnInstance(workspaceId, Scope.of(reader), changeId)
                .getFirst();
        Set<Long> awaiting = queries.findAwaitingReviewerIds(changeId);
        var coverage = queries.countCommitsOfPullRequest(changeId);
        return new ChangeContent(
                labels(pull),
                pull.getRequestedReviewers().stream()
                        .sorted(Comparator.comparing(
                                request -> request.getUser().getLogin()))
                        .map(request -> asked(request, gitLab(reader), awaiting))
                        .toList(),
                pull.getRequestedTeams().stream()
                        .map(request -> request.getTeam().getName())
                        .sorted()
                        .toList(),
                pull.getReviewersObservedAt(),
                commits(queries.findCommitsOfPullRequest(changeId, PageRequest.of(0, commitLimit + 1))),
                coverage.getStored(),
                coverage.getCaptured(),
                coverage.getCaptured() == 0
                        ? List.of()
                        : queries.findFileChangesOfPullRequest(changeId, PageRequest.of(0, fileLimit + 1)).stream()
                                .map(file -> new ChangedFile(
                                        file.getFilename(),
                                        file.getChangeType().name(),
                                        file.getAdditions(),
                                        file.getDeletions()))
                                .toList());
    }

    private static boolean gitLab(Reader reader) {
        return IntegrationKind.GITLAB.equals(reader.kind());
    }
}
