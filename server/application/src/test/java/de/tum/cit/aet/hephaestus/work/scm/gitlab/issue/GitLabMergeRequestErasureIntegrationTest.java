package de.tum.cit.aet.hephaestus.work.scm.gitlab.issue;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventService;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProof;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** An issue and a merge request of a GitLab project can have the same number. */
class GitLabMergeRequestErasureIntegrationTest extends BaseIntegrationTest {
    private static final int NUMBER = 5;
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private DeletedIssues deletedIssues;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private IssueCommentRepository comments;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewCommentRepository reviewComments;

    @Autowired
    private UserRepository users;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private ActivityEventService activity;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final String server = "https://" + Unique.name("gitlab") + ".example.test";
    private Repository repository;
    private User reviewer;
    private long workspaceId;
    private long otherWorkspaceId;

    @BeforeEach
    void store() {
        var provider = providers.save(new IdentityProvider(IdentityProviderType.GITLAB, server));
        reviewer = TestUserFactory.ensureUser(users, "reviewer", Unique.id(), provider);
        var stored = new Repository();
        stored.setNativeId(Unique.id());
        stored.setProviderId(Objects.requireNonNull(provider.getId()));
        stored.setName("widgets");
        stored.setNameWithOwner("acme/widgets");
        stored.setHtmlUrl(server + "/acme/widgets");
        stored.setDefaultBranch("main");
        stored.setVisibility(Repository.Visibility.PRIVATE);
        stored.setCreatedAt(AT);
        stored.setUpdatedAt(AT);
        repository = repositories.save(stored);
        workspaceId = workspace(Unique.name("merge-request-erasure"));
        otherWorkspaceId = workspace(Unique.name("merge-request-erasure-other"));
    }

    private long workspace(String slug) {
        return Objects.requireNonNull(WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace("acme").withSlug(slug),
                        server)
                .getId());
    }

    @Test
    void shouldEraseADeletedMergeRequestWithItsReviewsAndDiffComments() {
        var issue = issues.save(work(new Issue()));
        var mergeRequest = work(new PullRequest());
        mergeRequest.getClosingIssues().add(issue);
        mergeRequest = issues.save(mergeRequest);
        long review = commented(mergeRequest);
        var kept = new ArrayList<Long>();
        for (long workspace : List.of(workspaceId, otherWorkspaceId)) {
            long repositoryItem = item(workspace, ScmItemEvents.REPOSITORY, repository.getId(), null);
            long mergeRequestItem = item(workspace, ScmItemEvents.PULL_REQUEST, mergeRequest.getId(), repositoryItem);
            item(workspace, ScmItemEvents.PULL_REQUEST_REVIEW, review, mergeRequestItem);
            kept.add(repositoryItem);
            kept.add(item(workspace, ScmItemEvents.ISSUE, issue.getId(), repositoryItem));
            assertThat(activity.record(
                            workspace,
                            ActivityEventType.REVIEW_APPROVED,
                            AT,
                            reviewer.getId(),
                            repository.getId(),
                            ActivityTargetType.REVIEW,
                            review))
                    .isTrue();
        }

        var found = deletedIssues.findPullRequests(repository.getId(), Set.of(), saysDeleted(), () -> false);
        transactions.executeWithoutResult(status -> deletedIssues.erase(
                workspaceId, repository, IdentityProviderType.GITLAB, DeletedItemKind.MERGE_REQUEST, found));

        assertThat(found.issues())
                .containsExactly(
                        new StoredIssue(mergeRequest.getId(), mergeRequest.getNativeId(), NUMBER, null, null, null));
        long mergeRequestId = mergeRequest.getId();
        Map.of(
                        "issue_comment", "issue_id",
                        "pull_request_review", "pull_request_id",
                        "pull_request_review_thread", "pull_request_id",
                        "pull_request_review_comment", "pull_request_id",
                        "pull_request_closing_issue", "pull_request_id")
                .forEach((table, column) -> assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM " + table + " WHERE " + column + " = ?",
                                Long.class,
                                mergeRequestId))
                        .as(table)
                        .isZero());
        assertThat(jdbc.queryForList("SELECT id FROM issue WHERE repository_id = ?", Long.class, repository.getId()))
                .containsExactly(issue.getId());
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item WHERE removed_at IS NULL AND workspace_id IN (?, ?)",
                        Long.class,
                        workspaceId,
                        otherWorkspaceId))
                .containsExactlyInAnyOrderElementsOf(kept);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE target_type = 'review' AND workspace_id IN (?, ?)",
                        Long.class,
                        workspaceId,
                        otherWorkspaceId))
                .isZero();
    }

    private long item(long workspace, ItemKind kind, long source, @Nullable Long parent) {
        return Objects.requireNonNull(
                transactions.execute(status -> items.upsert(new ItemRegistration(workspace, kind, source, parent, null))
                        .itemId()));
    }

    /** @return the review */
    private long commented(PullRequest mergeRequest) {
        var note = new IssueComment();
        note.setNativeId(Unique.id());
        note.setProviderId(repository.getProviderId());
        note.setIssue(mergeRequest);
        note.setAuthor(reviewer);
        note.setBody("a note");
        note.setHtmlUrl(mergeRequest.getHtmlUrl() + "#note_1");
        note.setAuthorAssociation(AuthorAssociation.MEMBER);
        note.setCreatedAt(AT);
        comments.save(note);
        var review = new PullRequestReview();
        review.setNativeId(Unique.id());
        review.setProviderId(repository.getProviderId());
        review.setPullRequest(mergeRequest);
        review.setAuthor(reviewer);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setBody("a review");
        review.setHtmlUrl(mergeRequest.getHtmlUrl() + "#note_2");
        review.setSubmittedAt(AT);
        review = reviews.save(review);
        var thread = new PullRequestReviewThread();
        thread.setNativeId(Unique.id());
        thread.setProviderId(repository.getProviderId());
        thread.setPullRequest(mergeRequest);
        thread.setPath("src/Main.java");
        thread.setLine(12);
        thread.setCreatedAt(AT);
        thread = threads.save(thread);
        var root = diffComment(mergeRequest, review, thread, null);
        diffComment(mergeRequest, review, thread, root);
        thread.setRootComment(root);
        threads.save(thread);
        return review.getId();
    }

    private PullRequestReviewComment diffComment(
            PullRequest mergeRequest,
            PullRequestReview review,
            PullRequestReviewThread thread,
            @Nullable PullRequestReviewComment repliesTo) {
        var comment = new PullRequestReviewComment();
        comment.setNativeId(Unique.id());
        comment.setProviderId(repository.getProviderId());
        comment.setPullRequest(mergeRequest);
        comment.setReview(review);
        comment.setThread(thread);
        comment.setInReplyTo(repliesTo);
        comment.setAuthor(reviewer);
        comment.setBody("a diff comment");
        comment.setPath("src/Main.java");
        comment.setLine(12);
        comment.setHtmlUrl(mergeRequest.getHtmlUrl() + "#note_3");
        comment.setCreatedAt(AT);
        return reviewComments.save(comment);
    }

    private <T extends Issue> T work(T item) {
        item.setNativeId(Unique.id());
        item.setProviderId(repository.getProviderId());
        item.setRepository(repository);
        item.setNumber(NUMBER);
        item.setTitle("words");
        item.setState(Issue.State.OPEN);
        item.setHtmlUrl(repository.getHtmlUrl() + "/-/work/" + item.getNativeId());
        item.setCreatedAt(AT);
        item.setUpdatedAt(AT);
        return item;
    }

    private static IssueProof saysDeleted() {
        return new IssueProof() {
            @Override
            public boolean showsRepository() {
                return true;
            }

            @Override
            public boolean isGone(StoredIssue item) {
                return true;
            }
        };
    }
}
