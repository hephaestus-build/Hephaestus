package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.work.evidence.pin.ChangeCopies;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A review captures GitHub's work from GitHub's own tables. No row of this test is in a table of another tool. */
class GitHubStoredWorkIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://github.com";

    @Autowired
    private ScmItemService sources;

    @Autowired
    private StoredWorkReader stored;

    @Autowired
    private GitHubWorkRows rows;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedRepositoryRepository connected;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewCommentRepository lineComments;

    @Autowired
    private IssueCommentRepository comments;

    @Autowired
    private UserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long connectionId;
    private long providerId;
    private Repository repository;
    private ItemRef root;
    private User author;

    @BeforeEach
    void connectARepository() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)));
        providerId = Objects.requireNonNull(provider.getId());
        String slug = "stored-" + UUID.randomUUID();
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, slug).withSlug(slug),
                installation);
        workspaceId = workspace.getId();
        connectionId = WorkspaceTestFixtures.sourceId(workspaceId);
        author = users.saveAndFlush(TestUserFactory.createUser(nativeId(), "author-" + UUID.randomUUID(), provider));
        repository = repositories.saveAndFlush(repository(slug + "/source"));
        connected.saveAndFlush(connectedRepository());
        root = StoredWorkFixtures.selectPlace(workspaceId, connectionId, repository.getId());
    }

    @Test
    void keepsTheCurrentChangeAndTheOneWithTheThread(@Autowired ArtifactRecords records) {
        var pull = pullRequest(7, true);
        lineComment(pull, PullRequestReview.State.COMMENTED, "Discuss the original change.");
        jdbc.update("UPDATE github.pull_request SET head_sha=? WHERE id=?", "c".repeat(40), pull.getId());
        new ChangeCopies(records, item(pull)).verifyRelease();
    }

    @Test
    void shouldCaptureAnIssueWithItsCommentsAtTheRevisionThatWasPinned() {
        var issue = issue(9, 1);
        comment(issue, null, "It fails twice.");
        var pinned = sources.pin(item(issue), null);
        var kinds = Set.of(IssueContentSource.CORE, IssueContentSource.COMMENTS);

        var captured = capture(pinned, kinds);

        assertThat(text(captured)).contains("Read a file twice", "The second read fails.", "It fails twice.");
        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.COMPLETE);
        assertThat(captured.captureLimitations()).isEmpty();
        assertThat(untimed(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(untimed(captured));

        jdbc.update("UPDATE github.issue SET title = 'Another title' WHERE id = ?", issue.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldCaptureAPullRequestWithoutTheCommentsOfAPendingReview() {
        var pull = pullRequest(7, true);
        comment(null, pull, "Please look at the names.");
        lineComment(pull, PullRequestReview.State.COMMENTED, "This name says nothing.");
        lineComment(pull, PullRequestReview.State.PENDING, "A draft that nobody sent.");
        var pinned = sources.pin(item(pull), null);
        var kinds = Set.of(
                PullRequestContentSource.CORE, PullRequestContentSource.COMMENTS, ReviewThreadContentSource.KIND);

        var captured = capture(pinned, kinds);

        assertThat(text(captured))
                .contains("Close files", "This name says nothing.")
                .doesNotContain("A draft that nobody sent.");
        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.COMPLETE)
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.COMPLETE);
        assertThat(untimed(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(untimed(captured));

        jdbc.update("UPDATE github.pull_request SET head_sha = ? WHERE id = ?", "c".repeat(40), pull.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldNameTheCommentsOfAnIssueThatAreNotStored() {
        var issue = issue(9, 2);
        comment(issue, null, "One of two.");

        var captured = capture(sources.pin(item(issue), null), Set.of(IssueContentSource.COMMENTS));

        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(IssueContentSource.COMMENTS, List.of("COMMENTS_NOT_READ_WHOLE"));
    }

    @Test
    void shouldNameTheDiscussionOfAPullRequestThatWasNotReadWhole() {
        var pull = pullRequest(7, null);

        var captured = capture(sources.pin(item(pull), null), Set.of(PullRequestContentSource.COMMENTS));

        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(PullRequestContentSource.COMMENTS, List.of("DISCUSSION_NOT_READ_WHOLE"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCaptureNothingAfterTheWorkspaceStoppedTheRepository(boolean change) {
        var item = change ? item(pullRequest(7, true)) : item(issue(9, 0));
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM github.connected_repository WHERE workspace_id = ?", workspaceId);

        assertRefused(
                pinned,
                Set.of(change ? PullRequestContentSource.CORE : IssueContentSource.CORE),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldReadTheIssuesThatAPullRequestClosesAndNoPullRequestAsAnIssue() {
        var closed = issue(9, 0);
        var other = issue(10, 0);
        var pull = pullRequest(7, true);
        long id = Objects.requireNonNull(pull.getId());
        var deleted = pullRequest(11, true);
        jdbc.update("UPDATE github.pull_request SET deleted_at = now() WHERE id = ?", deleted.getId());
        long named = repository.getId();
        repository = repositories.saveAndFlush(repository("elsewhere-" + UUID.randomUUID() + "/source"));
        var elsewhere = issue(10, 0);
        pullRequest(9, true);
        for (var issue : List.of(elsewhere, closed))
            jdbc.update(
                    "INSERT INTO github.pull_request_closing_issue (pull_request_id, issue_id) VALUES (?, ?)",
                    id,
                    issue.getId());

        assertThat(stored.closedBy(id))
                .as("also of another repository, in the order of the repositories")
                .extracting(found -> found.work().id())
                .containsExactly(closed.getId(), elsewhere.getId());
        assertThat(stored.issues(named, List.of(7, 10, 11)))
                .extracting(found -> found.work().id())
                .containsExactly(other.getId());
        assertThat(stored.changesNumbered(named, List.of(7, 9, 10, 11))).containsOnly(Map.entry(7, id));
    }

    @Test
    void shouldShowAPullRequestWithoutWhatNobodySentOrGitHubDidNotSay() {
        var pull = pullRequest(7, true);
        long id = Objects.requireNonNull(pull.getId());
        comment(null, pull, "Please look at the names.");
        lineComment(pull, PullRequestReview.State.COMMENTED, "This name says nothing.");
        lineComment(pull, PullRequestReview.State.PENDING, "A draft that nobody sent.");
        jdbc.update("UPDATE github.review_thread SET node_id = 'thread-of-' || id WHERE pull_request_id = ?", id);

        var shown = rows.work(ScmItemEvents.PULL_REQUEST, id).orElseThrow();

        assertThat(shown.path()).isEqualTo(repository.getNameWithOwner());
        assertThat(shown.state()).isEqualTo("OPEN");
        assertThat(shown.commits()).as("GitHub did not send the counts yet").isNull();
        assertThat(shown.changedFiles()).isNull();
        var history = rows.happened().history(ScmItemEvents.PULL_REQUEST, id, 0, 10);
        assertThat(rows.happened().history(ScmItemEvents.PULL_REQUEST, id, 2, 10))
                .isEqualTo(history.subList(2, history.size()));
        assertThat(history)
                .extracting(ToolWorkHistory.Event::kind)
                .containsExactlyInAnyOrder("PULL_REQUEST_OPENED", "COMMENTED", "CODE_COMMENTED", "REVIEW_COMMENTED");
        assertThat(rows.happened().replies(id, 10)).singleElement().satisfies(reply -> {
            assertThat(reply.body()).isEqualTo("This name says nothing.");
            assertThat(reply.threadId()).startsWith("thread-of-");
            assertThat(reply.line()).isEqualTo(3);
        });
        assertThat(rows.people(ScmItemEvents.PULL_REQUEST, id)).singleElement().satisfies(person -> {
            assertThat(person.role()).isEqualTo(ToolWorkRows.Role.AUTHOR);
            assertThat(person.account().login()).isEqualTo(author.getLogin());
        });
        assertThat(rows.work(ScmItemEvents.ISSUE, id)).isEmpty();
    }

    @Test
    void shouldShowAReviewerAsAskedWhileGitHubWaitsForTheReview() {
        var pull = pullRequest(7, true);
        long id = Objects.requireNonNull(pull.getId());
        var provider = providers.findById(providerId).orElseThrow();
        var asked = users.saveAndFlush(TestUserFactory.createUser(nativeId(), "asked-" + UUID.randomUUID(), provider));
        var done = users.saveAndFlush(TestUserFactory.createUser(nativeId(), "done-" + UUID.randomUUID(), provider));
        review(pull, asked, PullRequestReview.State.APPROVED);
        review(pull, done, PullRequestReview.State.CHANGES_REQUESTED);
        review(pull, done, PullRequestReview.State.COMMENTED);
        jdbc.update(
                "INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)", id, asked.getId());

        assertThat(rows.reviewers(List.of(id)).get(id))
                .extracting(reviewer -> reviewer.account().login(), ToolWorkRows.Reviewer::standing)
                .containsExactlyInAnyOrder(
                        tuple(asked.getLogin(), ToolWorkRows.Standing.REQUESTED),
                        tuple(done.getLogin(), ToolWorkRows.Standing.CHANGES_REQUESTED));
        assertThat(rows.requestedTeams(id, List.of(1L))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldShowNothingOfWorkThatGitHubDeletedOrAnErasedPersonWrote(boolean erased) {
        var issue = issue(9, 0);
        long id = Objects.requireNonNull(issue.getId());
        assertThat(rows.work(ScmItemEvents.ISSUE, id)).isPresent();

        jdbc.update(
                erased
                        ? "UPDATE github.issue SET authored_text_erased = true WHERE id = ?"
                        : "UPDATE github.issue SET deleted_at = now() WHERE id = ?",
                id);

        assertThat(rows.work(ScmItemEvents.ISSUE, id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAnswerNothingForWorkWithoutARowOfGitHub(boolean change) {
        GitHubWork work = change ? pullRequest(7, true) : issue(9, 0);
        long id = Objects.requireNonNull(work.getId());
        var item = item(work);
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM github." + (change ? "pull_request" : "issue") + " WHERE id = ?", id);

        assertThat(stored.revision(id)).isEmpty();
        assertThat(stored.issue(id)).isEmpty();
        assertThat(stored.change(id)).isEmpty();
        assertThat(stored.discussion(id)).isEmpty();
        assertThat(stored.messages(id)).isEmpty();
        assertThatThrownBy(
                        () -> capture(pinned, Set.of(change ? PullRequestContentSource.CORE : IssueContentSource.CORE)))
                .isInstanceOf(ItemCaptureException.class);
    }

    private void assertRefused(ItemSnapshot pinned, Set<SourceKind> kinds, ItemCaptureCode code) {
        assertThatThrownBy(() -> capture(pinned, kinds))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    private CaptureContribution capture(ItemSnapshot pinned, Set<SourceKind> kinds) {
        return sources.capture(pinned, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.5.0", 3));
    }

    /** Without the time of the capture, which is the only difference between two captures of one version. */
    private static String untimed(CaptureContribution captured) {
        var at = Pattern.compile("\"captured_at\" : \"([^\"]+)\"").matcher(text(captured));
        return at.find() ? text(captured).replace(at.group(1), "") : text(captured);
    }

    private static String text(CaptureContribution captured) {
        return captured.files().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(file -> file.getKey() + "\n" + new String(file.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("\n"));
    }

    private ItemRef item(GitHubWork work) {
        return StoredWorkFixtures.selectWork(workspaceId, root.itemId(), work.getId());
    }

    private Issue issue(int number, int commentsCount) {
        var issue = new Issue();
        describe(issue, number, "Read a file twice", "The second read fails.");
        issue.setCommentsCount(commentsCount);
        return issues.saveAndFlush(issue);
    }

    private PullRequest pullRequest(int number, @Nullable Boolean readWhole) {
        var pull = new PullRequest();
        describe(pull, number, "Close files", "Closes each file after the read.");
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pullRequests.saveAndFlush(pull);
        jdbc.update("UPDATE github.pull_request SET discussion_read_whole = ? WHERE id = ?", readWhole, pull.getId());
        return pull;
    }

    private void describe(GitHubWork work, int number, String title, String body) {
        work.setProviderId(providerId);
        work.setRepository(repository);
        work.setNativeId(nativeId());
        work.setNumber(number);
        work.setTitle(title);
        work.setBody(body);
        work.setState(GitHubWork.State.OPEN);
        work.setAuthor(author);
        work.setHtmlUrl(repository.getHtmlUrl() + "/issues/" + number);
        work.setCreatedAt(Instant.now());
        work.setUpdatedAt(Instant.now());
    }

    private void comment(@Nullable Issue issue, @Nullable PullRequest pull, String body) {
        var comment = new IssueComment();
        comment.setProviderId(providerId);
        comment.setNativeId(nativeId());
        comment.setIssue(issue);
        comment.setPullRequest(pull);
        comment.setAuthor(author);
        comment.setBody(body);
        comment.setHtmlUrl(repository.getHtmlUrl() + "#comment");
        comment.setCreatedAt(Instant.now());
        comment.setUpdatedAt(Instant.now());
        comments.saveAndFlush(comment);
    }

    private PullRequestReview review(PullRequest pull, User reviewer, PullRequestReview.State state) {
        var review = new PullRequestReview();
        review.setProviderId(providerId);
        review.setNativeId(nativeId());
        review.setPullRequest(pull);
        review.setAuthor(reviewer);
        review.setState(state);
        review.setHtmlUrl(pull.getHtmlUrl() + "#review");
        review.setSubmittedAt(state == PullRequestReview.State.PENDING ? null : Instant.now());
        review.setCommitId(pull.getHeadRefOid());
        return reviews.saveAndFlush(review);
    }

    private void lineComment(PullRequest pull, PullRequestReview.State state, String body) {
        var review = review(pull, author, state);
        var thread = new PullRequestReviewThread();
        thread.setProviderId(providerId);
        thread.setNativeId(nativeId());
        thread.setPullRequest(pull);
        thread.setPath("Files.java");
        thread.setLine(3);
        thread = threads.saveAndFlush(thread);
        var comment = new PullRequestReviewComment();
        comment.setProviderId(providerId);
        comment.setNativeId(nativeId());
        comment.setPullRequest(pull);
        comment.setReview(review);
        comment.setThread(thread);
        comment.setAuthor(author);
        comment.setPath("Files.java");
        comment.setLine(3);
        comment.setOriginalLine(3);
        comment.setSide(PullRequestReviewComment.Side.RIGHT);
        comment.setCommitId(pull.getHeadRefOid());
        comment.setOriginalCommitId(pull.getHeadRefOid());
        comment.setBody(body);
        comment.setHtmlUrl(pull.getHtmlUrl() + "#line");
        comment.setCreatedAt(Instant.now());
        comment.setUpdatedAt(Instant.now());
        lineComments.saveAndFlush(comment);
    }

    private Repository repository(String path) {
        var created = new Repository();
        created.setNativeId(nativeId());
        created.setProviderId(providerId);
        created.setName("source");
        created.setNameWithOwner(path);
        created.setHtmlUrl(SERVER + "/" + path);
        created.setDefaultBranch("main");
        created.setVisibility(Repository.Visibility.PUBLIC);
        created.setCreatedAt(Instant.now());
        created.setUpdatedAt(Instant.now());
        return created;
    }

    private ConnectedRepository connectedRepository() {
        var row = new ConnectedRepository();
        row.setWorkspaceId(workspaceId);
        row.setConnectionId(connectionId);
        row.setProviderId(providerId);
        row.setNameWithOwner(repository.getNameWithOwner());
        row.setNativeId(repository.getNativeId());
        return row;
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
