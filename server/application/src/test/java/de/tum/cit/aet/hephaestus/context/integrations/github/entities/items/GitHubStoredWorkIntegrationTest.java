package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ChangeCopies;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

/** A review captures GitHub's work from GitHub's own tables. No row of this test is in a table of another tool. */
class GitHubStoredWorkIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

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
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long workspaceId;
    private long connectionId;
    private long serverId;
    private Repository repository;
    private ItemRef root;
    private ProviderUser author;

    @BeforeEach
    void connectARepository() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)));
        serverId = Objects.requireNonNull(provider.getId());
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefusePinningAfterTheWorkspaceStoppedTheRepository(boolean change) {
        var item = change ? item(pullRequest(7, true)) : item(issue(9, 0));
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM github.connected_repository WHERE workspace_id = ?", workspaceId);

        assertRefused(pinned, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldReadTheIssuesThatAPullRequestClosesAndNoPullRequestAsAnIssue() {
        var closed = issue(9, 0);
        var other = issue(10, 0);
        var pull = pullRequest(7, true);
        long id = Objects.requireNonNull(pull.getId());
        var deleted = pullRequest(11, true);
        jdbc.update(
                "UPDATE github.pull_request SET deleted_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()),
                deleted.getId());
        long named = repository.getId();
        repository = repositories.saveAndFlush(repository("elsewhere-" + UUID.randomUUID() + "/source"));
        var elsewhere = issue(10, 0);
        pullRequest(9, true);
        for (var issue : List.of(elsewhere, closed)) StoredWorkFixtures.closes(workspaceId, id, issue.getId());

        assertThat(stored.closedBy(StoredWorkFixtures.selected(workspaceId, id)))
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

        var shown = rows.work(workspaceId, ScmItemEvents.PULL_REQUEST, id).orElseThrow();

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
        assertThat(rows.work(workspaceId, ScmItemEvents.ISSUE, id)).isEmpty();
    }

    @Test
    void shouldShowTheChecksWithTheirOwnCommitWhenASyncReplacesThemDuringTheRead(
            @Autowired MeetingTransactions meetings, @Autowired TransactionOperations transactions) {
        long id = Objects.requireNonNull(pullRequest(7, true).getId());
        Function<HeadCheckRuns, Boolean> sync = runs -> transactions.execute(status -> {
            var row = pullRequests.findById(id).orElseThrow();
            row.setHeadRefOid(runs.sha());
            return row.observeHeadCheckRuns(runs);
        });
        assertThat(sync.apply(runs("a", "first"))).isTrue();
        assertThat(pullRequests.findHeadCheckRuns(workspaceId, id)).isEmpty();
        StoredWorkFixtures.selectWork(workspaceId, root.itemId(), id);
        assertThat(pullRequests.findHeadCheckRuns(workspaceId + 1, id)).isEmpty();
        var next = runs("b", "second", "third");

        var met = meetings.meet(
                Tx.stopping(() -> rows.work(workspaceId, ScmItemEvents.PULL_REQUEST, id), "from github.pull_request "),
                Tx.running(() -> sync.apply(next)));

        var shown = met.first().orElseThrow();
        assertThat(shown.sha()).as("the head of the first statement").isEqualTo("a".repeat(40));
        assertThat(shown.runs()).isEqualTo(next);
    }

    private static HeadCheckRuns runs(String commit, String... names) {
        var at = Instant.parse("2026-12-01T10:00:00Z");
        return new HeadCheckRuns(
                commit.repeat(40),
                Stream.of(names)
                        .map(name -> new HeadCheckRuns.Run(
                                name,
                                null,
                                "success",
                                true,
                                null,
                                at,
                                at,
                                new HeadCheckRuns.Occurrence(
                                        HeadCheckRuns.Kind.CHECK_RUN, "CR_" + name, null, "completed", "success")))
                        .toList(),
                true,
                at,
                null);
    }

    @Test
    void shouldShowAReviewerAsAskedWhileGitHubWaitsForTheReview() {
        var pull = pullRequest(7, true);
        long id = Objects.requireNonNull(pull.getId());
        var provider = providers.findById(serverId).orElseThrow();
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
        assertThat(rows.work(workspaceId, ScmItemEvents.ISSUE, id)).isPresent();

        jdbc.update(
                erased
                        ? "UPDATE github.issue SET authored_text_erased = ? WHERE id = ?"
                        : "UPDATE github.issue SET deleted_at = ? WHERE id = ?",
                erased ? true : Timestamp.from(Instant.now()),
                id);

        assertThat(rows.work(workspaceId, ScmItemEvents.ISSUE, id)).isEmpty();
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
        assertThatThrownBy(() -> sources.pin(pinned.item(), pinned.version())).isInstanceOf(ItemCaptureException.class);
    }

    private void assertRefused(ItemSnapshot pinned, ItemCaptureCode code) {
        assertThatThrownBy(() -> sources.pin(pinned.item(), pinned.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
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
        work.setServerId(serverId);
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
        comment.setServerId(serverId);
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

    private PullRequestReview review(PullRequest pull, ProviderUser reviewer, PullRequestReview.State state) {
        var review = new PullRequestReview();
        review.setServerId(serverId);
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
        thread.setServerId(serverId);
        thread.setNativeId(nativeId());
        thread.setNodeId("thread-of-" + thread.getNativeId());
        thread.setPullRequest(pull);
        thread.setPath("Files.java");
        thread.setLine(3);
        thread = threads.saveAndFlush(thread);
        var comment = new PullRequestReviewComment();
        comment.setServerId(serverId);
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
        created.setServerId(serverId);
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
        row.setServerId(serverId);
        row.setNameWithOwner(repository.getNameWithOwner());
        row.setNativeId(repository.getNativeId());
        return row;
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
