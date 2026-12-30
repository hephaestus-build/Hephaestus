package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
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
    private static final String SERVER = "https://gitlab.example.test";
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

    private Repository repository;
    private User reviewer;
    private long workspaceId;
    private long otherWorkspaceId;
    private long nextId = 7000;

    @BeforeEach
    void store() {
        databaseTestUtils.cleanDatabase();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, SERVER)
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.GITLAB, SERVER)));
        reviewer = TestUserFactory.ensureUser(users, "reviewer", nextId++, provider);
        var stored = new Repository();
        stored.setNativeId(nextId++);
        stored.setProviderId(Objects.requireNonNull(provider.getId()));
        stored.setName("widgets");
        stored.setNameWithOwner("acme/widgets");
        stored.setHtmlUrl(SERVER + "/acme/widgets");
        stored.setDefaultBranch("main");
        stored.setVisibility(Repository.Visibility.PRIVATE);
        stored.setCreatedAt(AT);
        stored.setUpdatedAt(AT);
        repository = repositories.save(stored);
        workspaceId = workspace("merge-request-erasure");
        otherWorkspaceId = workspace("merge-request-erasure-other");
    }

    private long workspace(String slug) {
        return Objects.requireNonNull(WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace("acme").withSlug(slug),
                        SERVER)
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
            long repositoryItem = items.importRoot(
                            new ItemRegistration(workspace, ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                            WorkspaceTestFixtures.sourceId(workspace))
                    .itemId();
            long mergeRequestItem = item(workspace, ScmItemEvents.PULL_REQUEST, mergeRequest.getId(), repositoryItem);
            item(workspace, ScmItemEvents.PULL_REQUEST_REVIEW, review, mergeRequestItem);
            kept.add(repositoryItem);
            kept.add(item(workspace, ScmItemEvents.ISSUE, issue.getId(), repositoryItem));
            // Without its repository: neither workspace monitors it here.
            Boolean recorded = transactions.execute(status -> activity.record(
                    workspace,
                    ActivityEventType.REVIEW_APPROVED,
                    AT,
                    reviewer.getId(),
                    null,
                    ActivityTargetType.REVIEW,
                    review));
            assertThat(recorded).isTrue();
        }

        var found = deletedIssues.findPullRequests(repository.getId(), Set.of(), saysDeleted(), () -> false);
        transactions.executeWithoutResult(status -> deletedIssues.erase(
                workspaceId, repository, IdentityProviderType.GITLAB, DeletedItemKind.MERGE_REQUEST, found));

        assertThat(found.issues())
                .containsExactly(
                        new StoredIssue(mergeRequest.getId(), mergeRequest.getNativeId(), NUMBER, null, null, null));
        for (String table : Set.of(
                "issue_comment",
                "pull_request_review",
                "pull_request_review_thread",
                "pull_request_review_comment",
                "pull_request_closing_issue"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class))
                    .as(table)
                    .isZero();
        assertThat(jdbc.queryForList("SELECT id FROM issue", Long.class)).containsExactly(issue.getId());
        assertThat(jdbc.queryForList("SELECT id FROM item WHERE removed_at IS NULL", Long.class))
                .containsExactlyInAnyOrderElementsOf(kept);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM activity_event WHERE target_type = 'review'", Long.class))
                .isZero();
    }

    private long item(long workspace, ItemKind kind, long source, long parent) {
        return Objects.requireNonNull(
                transactions.execute(status -> items.upsert(new ItemRegistration(workspace, kind, source, parent, null))
                        .itemId()));
    }

    /** @return the review */
    private long commented(PullRequest mergeRequest) {
        var note = new IssueComment();
        note.setNativeId(nextId++);
        note.setProviderId(repository.getProviderId());
        note.setIssue(mergeRequest);
        note.setAuthor(reviewer);
        note.setBody("a note");
        note.setHtmlUrl(mergeRequest.getHtmlUrl() + "#note_1");
        note.setAuthorAssociation(AuthorAssociation.MEMBER);
        note.setCreatedAt(AT);
        comments.save(note);
        var review = new PullRequestReview();
        review.setNativeId(nextId++);
        review.setProviderId(repository.getProviderId());
        review.setPullRequest(mergeRequest);
        review.setAuthor(reviewer);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setBody("a review");
        review.setHtmlUrl(mergeRequest.getHtmlUrl() + "#note_2");
        review.setSubmittedAt(AT);
        review = reviews.save(review);
        var thread = new PullRequestReviewThread();
        thread.setNativeId(nextId++);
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
        comment.setNativeId(nextId++);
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
        item.setNativeId(nextId++);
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
