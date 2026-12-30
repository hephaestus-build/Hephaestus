package de.tum.cit.aet.hephaestus.agentruns.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The comments on one pull request that a workspace's own delivery records name, matched against the mirror. */
class DeliveredPullRequestCommentAdapterIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private JdbcTemplate jdbc;

    private long recipientAccountId;

    @Autowired
    private DeliveredPullRequestCommentLookup lookup;

    @Autowired
    private DeliveredIssueCommentLookup issues;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private ItemOrigins origins;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IssueRepository storedIssues;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private IssueCommentRepository comments;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewCommentRepository inlineComments;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private FeedbackCopyRepository copies;

    private record Source(long workspaceId, long providerId) {}

    private final Map<Source, Long> sources = new HashMap<>();

    private Workspace workspace;
    private Workspace elsewhere;
    private User owner;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        owner = persistUser("provenance-owner");
        workspace = createWorkspace("provenance", "Provenance", "provenance", AccountType.ORG, owner);
        elsewhere = createWorkspace("provenance-other", "Other", "provenance-other", AccountType.ORG, owner);
        recipientAccountId = accountId(owner);
    }

    @Test
    void shouldFindOnlySummariesOfTheSameIssueAcrossWorkspacesEvenAfterRetraction() {
        var project = project(ensureGitLabProvider(), 90_002L);
        var issue = new Issue();
        issue.setNativeId(44L);
        issue.setProviderId(project.getProviderId());
        issue.setRepository(project);
        issue.setNumber(7);
        issue.setTitle("An issue");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(owner);
        issue.setHtmlUrl(project.getHtmlUrl() + "/-/issues/7");
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        long issueId = storedIssues.save(issue).getId();
        for (var scope : Set.of(workspace, elsewhere)) {
            var parent = itemWriter.importRoot(
                    new ItemRegistration(scope.getId(), ScmItemEvents.REPOSITORY, project.getId(), null, null),
                    source(scope, project));
            var item = itemWriter.upsert(
                    new ItemRegistration(scope.getId(), ScmItemEvents.ISSUE, issueId, parent.itemId(), null));
            var summary =
                    RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, FeedbackState.DELIVERED);
            copy(summary, FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/" + scope.getId(), null);
            jdbc.update(
                    "UPDATE comment_placement SET state='RETRACTED',seen='GONE',wanted='GONE' WHERE workspace_id=? AND owner_id=?",
                    scope.getId(),
                    summary.getId());
            copy(
                    RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, FeedbackState.DELIVERED),
                    FeedbackCopyKind.LINE_NOTE,
                    "gid://gitlab/Note/987654321",
                    null);
        }
        var result = reads.measure(() -> issues.findForIssue(issueId, ScmItemEvents.ISSUE));
        assertThat(result.value()).containsExactlyInAnyOrder(workspace.getId(), elsewhere.getId());
        assertThat(result.cost().statements()).isEqualTo(2);
        assertThat(issues.findForIssue(issueId + 1, ScmItemEvents.ISSUE)).isEmpty();
    }

    @Test
    void shouldReadTheToolOfRemovedWorkOnlyInItsOwnWorkspace() {
        var work = pullRequest(ensureGitLabProvider(), 90_001L, 7);
        var item = imported(workspace, work);
        jdbc.update("UPDATE item SET removed_at=now() WHERE workspace_id=? AND id=?", workspace.getId(), item.itemId());
        assertThat(origins.origin(workspace.getId(), item.itemId()))
                .isEqualTo(new ItemOrigins.Origin("scm.pull_request", "GITLAB"));
        assertThat(origins.origin(elsewhere.getId(), item.itemId())).isNull();
        assertThat(origins.origin(workspace.getId(), -1L)).isNull();
    }

    @Test
    void shouldReturnEveryRecordedGitLabNoteOnTheMergeRequestWhateverBecameOfItsFeedback() {
        IdentityProvider gitlab = ensureGitLabProvider();
        PullRequest work = pullRequest(gitlab, 91_001L, 7);
        PullRequest otherWork = pullRequest(gitlab, 91_002L, 8);
        // Markerless and edited bodies: provenance does not read them.
        for (long note : new long[] {101, 102, 103, 104, 109}) general(work, note, "Edited without a marker");
        for (long note : new long[] {201, 202, 209}) inline(work, note);
        general(otherWork, 301, "Another merge request");

        copy(save(workspace, work, FeedbackState.REPLACED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/101", null);
        copy(save(workspace, work, FeedbackState.FAILED), FeedbackCopyKind.FILE_NOTE, "gid://gitlab/Note/102", null);
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "gid://gitlab/DiffNote/201",
                null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, null, null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "103", null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/104", null);
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "gid://gitlab/DiffNote/202",
                null);
        // Identities that exist on this merge request, but were recorded for other work or another workspace.
        copy(
                save(workspace, otherWork, FeedbackState.DELIVERED),
                FeedbackCopyKind.SUMMARY,
                "gid://gitlab/Note/109",
                null);
        copy(save(elsewhere, work, FeedbackState.DELIVERED), FeedbackCopyKind.LINE_NOTE, "gid://gitlab/Note/209", null);

        var recorded = reads.measure(
                () -> lookup.findForPullRequest(workspace.getId(), work.getId(), ScmItemEvents.PULL_REQUEST));
        assertThat(recorded.cost().statements()).isEqualTo(3);
        assertThat(recorded.value())
                .isEqualTo(new CommentIds(Set.of(101L, 102L, 103L, 104L), Set.of(201L, 202L), Set.of()));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.getId(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(209L), Set.of()));
        assertThat(lookup.findForPullRequest(workspace.getId(), otherWork.getId(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
    }

    @Test
    void shouldMatchGitHubCopiesOnlyByThePermalinkOfTheirOwnCommentKind() {
        IdentityProvider github = ensureGitHubProvider();
        PullRequest work = pullRequest(github, 92_001L, 7);
        String url = work.getHtmlUrl();
        general(work, 5_001, "Summary");
        general(work, 7_001, "A reviewer's comment");
        inline(work, 5_001);
        inline(work, 6_001);

        copy(
                save(workspace, work, FeedbackState.REPLACED),
                FeedbackCopyKind.SUMMARY,
                "IC_kwDOsummary",
                url + "#issuecomment-5001");
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "PRRC_kwDOinline",
                url + "#discussion_r6001");
        // Neither a GitLab identity nor an opaque reference without its permalink names a GitHub comment.
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/7001", null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "IC_kwDOunmapped", null);

        assertThat(lookup.findForPullRequest(workspace.getId(), work.getId(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(5_001L), Set.of(6_001L), Set.of()));
    }

    @Test
    void shouldIdentifyARecordedGitHubReviewWithoutUsingItsBodyOrAnotherWorkspacesReceipt() {
        var work = pullRequest(ensureGitHubProvider(), 93_001L, 7);
        var review = new PullRequestReview();
        review.setProviderId(work.getProviderId());
        review.setPullRequest(work);
        review.setNativeId(8_001L);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setBody("Edited review without a marker");
        review.setHtmlUrl(work.getHtmlUrl() + "#pullrequestreview-8001");
        reviews.saveAndFlush(review);
        copy(
                save(workspace, work, FeedbackState.REPLACED),
                FeedbackCopyKind.SUMMARY,
                "PRR_recorded",
                review.getHtmlUrl());
        assertThat(lookup.findForPullRequest(workspace.getId(), work.getId(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of(8_001L)));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.getId(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
    }

    @Test
    void shouldMatchAnswersOnlyToCommentsOnThisWorkInThisWorkspace() {
        for (var provider : List.of(ensureGitHubProvider(), ensureGitLabProvider())) {
            var work = pullRequest(provider, 94_001L, 7);
            var other = pullRequest(provider, 94_002L, 8);
            for (var scope : Set.of(workspace, elsewhere)) {
                imported(scope, work);
            }
            general(work, 101, "Edited command");
            inline(work, 201);
            general(other, 301, "/hephaestus review");
            String marker = marker(provider, 101);
            general(work, 102, "Already running.\n" + marker);
            inline(work, 202, "Nothing to post.\n" + marker(provider, 201));
            general(work, 103, "> Already running.\n> " + marker);
            general(work, 104, marker + "\nPlease try again.");
            inline(work, 203, "A reply below the answer");
            general(work, 105, marker(provider, 301));
            var found = reads.measure(
                    () -> lookup.findForPullRequest(workspace.getId(), work.getId(), ScmItemEvents.PULL_REQUEST));
            assertThat(found.value()).isEqualTo(new CommentIds(Set.of(102L), Set.of(202L), Set.of(), Set.of()));
            assertThat(found.cost().statements()).isEqualTo(3);
            assertThat(lookup.findForPullRequest(elsewhere.getId(), work.getId(), ScmItemEvents.PULL_REQUEST))
                    .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
        }
    }

    private String marker(IdentityProvider provider, long comment) {
        String key = "review-command:" + workspace.getId() + ":" + provider.getType() + ":" + comment;
        return DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspace.getId(), key));
    }

    private Repository project(IdentityProvider provider, long nativeId) {
        Repository project = new Repository();
        project.setNativeId(nativeId);
        project.setProviderId(Objects.requireNonNull(provider.getId()));
        project.setName("project-" + nativeId);
        project.setNameWithOwner("team/project-" + nativeId);
        project.setHtmlUrl(provider.getServerUrl() + "/team/project-" + nativeId);
        project.setDefaultBranch("main");
        return repositories.save(project);
    }

    private PullRequest pullRequest(IdentityProvider provider, long nativeId, int number) {
        Repository project = project(provider, nativeId);
        PullRequest work = new PullRequest();
        work.setNativeId(nativeId);
        work.setProviderId(Objects.requireNonNull(provider.getId()));
        work.setRepository(project);
        work.setNumber(number);
        work.setTitle("Provider work");
        work.setState(Issue.State.OPEN);
        work.setAuthor(owner);
        work.setHtmlUrl(project.getHtmlUrl() + "/pull/" + number);
        work.setCreatedAt(Instant.now());
        work.setUpdatedAt(Instant.now());
        return pullRequests.save(work);
    }

    private void general(PullRequest work, long nativeId, String body) {
        IssueComment comment = new IssueComment();
        comment.setNativeId(nativeId);
        comment.setProviderId(work.getProviderId());
        comment.setIssue(work);
        comment.setAuthor(owner);
        comment.setAuthorAssociation(AuthorAssociation.MEMBER);
        comment.setHtmlUrl(work.getHtmlUrl() + "#note_" + nativeId);
        comment.setBody(body);
        comments.save(comment);
    }

    private void inline(PullRequest work, long nativeId) {
        inline(work, nativeId, "Edited without a marker");
    }

    private void inline(PullRequest work, long nativeId, String body) {
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(nativeId);
        thread.setNodeId("thread-" + nativeId);
        thread.setProviderId(work.getProviderId());
        thread.setPullRequest(work);
        thread = threads.save(thread);
        PullRequestReviewComment comment = new PullRequestReviewComment();
        comment.setNativeId(nativeId);
        comment.setProviderId(work.getProviderId());
        comment.setPullRequest(work);
        comment.setThread(thread);
        comment.setPath("src/A.java");
        comment.setHtmlUrl(work.getHtmlUrl() + "#discussion_r" + nativeId);
        comment.setBody(body);
        inlineComments.save(comment);
    }

    private long source(Workspace scope, Repository project) {
        return sources.computeIfAbsent(new Source(scope.getId(), project.getProviderId()), key -> {
            connectActivitySource(
                    scope, gitProviderRepository.findById(key.providerId()).orElseThrow());
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT connection_id FROM workspace_source_provider WHERE workspace_id=? AND provider_id=?",
                    Long.class,
                    key.workspaceId(),
                    key.providerId()));
        });
    }

    private ItemRef imported(Workspace scope, PullRequest work) {
        var project = work.requireRepository();
        var parent = itemWriter.importRoot(
                new ItemRegistration(scope.getId(), ScmItemEvents.REPOSITORY, project.getId(), null, null),
                source(scope, project));
        return itemWriter.upsert(
                new ItemRegistration(scope.getId(), ScmItemEvents.PULL_REQUEST, work.getId(), parent.itemId(), null));
    }

    private Feedback save(Workspace scope, PullRequest work, FeedbackState state) {
        var item = imported(scope, work);
        return RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, state);
    }

    private void copy(Feedback parent, FeedbackCopyKind type, @Nullable String ref, @Nullable String url) {
        copies.saveAndFlush(RetainedFeedbackTestData.posted(parent, type, 0, ref, url));
    }
}
