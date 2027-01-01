package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.AssignedIssue;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.RequestedReview;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Hephaestus reads a developer's own GitHub work from GitHub's own tables. */
class GitHubOwnWorkIntegrationTest extends BaseIntegrationTest {
    private static final String SERVER = "https://github.com";
    private static final IssueLimits LIMITS = new IssueLimits(5, 5, 5);

    @Autowired
    private GitHubOwnWork work;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private UserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private IdentityProvider provider;
    private long providerId;
    private long workspaceId;
    private long repository;
    private long me;
    private long colleague;
    private Reader withoutGrant;
    private Reader withGrant;

    @BeforeEach
    void connectARepository() {
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, SERVER)));
        providerId = Objects.requireNonNull(provider.getId());
        String slug = "own-" + UUID.randomUUID();
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
        workspaceId = WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(installation, slug)
                                .withSlug(slug),
                        installation)
                .getId();
        long connection = WorkspaceTestFixtures.sourceId(workspaceId);
        me = user();
        colleague = user();
        repository = id();
        long nativeId = nativeId();
        jdbc.update("""
                INSERT INTO github.repository (id, native_id, provider_id, name, name_with_owner, html_url, visibility,
                    is_archived, is_disabled, is_private)
                VALUES (?, ?, ?, 'source', ?, ?, 'PRIVATE', false, false, true)
                """, repository, nativeId, providerId, slug + "/source", SERVER + "/" + slug + "/source");
        jdbc.update("""
                INSERT INTO github.connected_repository (workspace_id, connection_id, provider_id, name_with_owner,
                    native_id, generated_paths)
                VALUES (?, ?, ?, ?, ?, '[]')
                """, workspaceId, connection, providerId, slug + "/source", nativeId);
        withoutGrant = new Reader(providerId, IntegrationKind.GITHUB, List.of(me), Map.of());
        withGrant = new Reader(
                providerId,
                IntegrationKind.GITHUB,
                List.of(me),
                Map.of(new Source(connection, repository), Feature.ALL));
    }

    @Test
    void shouldShowTheWorkOfOthersOnlyWithAGrantAndTheOwnWorkAlways() {
        long mine = issue(1, me);
        long theirs = issue(2, colleague);
        for (long issue : List.of(mine, theirs)) assign(issue, me);
        long change = pullRequest(3, me);
        long asked = pullRequest(4, colleague);
        jdbc.update("INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)", asked, me);
        review(asked, me, "APPROVED");

        assertThat(work.assignedOpenIssues(workspaceId, withoutGrant))
                .extracting(AssignedIssue::id)
                .containsExactly(mine);
        assertThat(work.assignedOpenIssues(workspaceId, withGrant))
                .extracting(AssignedIssue::id)
                .containsExactlyInAnyOrder(mine, theirs);
        assertThat(work.pendingReviewRequests(workspaceId, withoutGrant)).isEmpty();
        assertThat(work.pendingReviewRequests(workspaceId, withGrant))
                .extracting(RequestedReview::id)
                .containsExactly(asked);
        assertThat(work.issue(workspaceId, withoutGrant, theirs, LIMITS)).isEmpty();
        assertThat(work.issue(workspaceId, withGrant, theirs, LIMITS)).isPresent();
        for (var reader : List.of(withoutGrant, withGrant)) {
            assertThat(work.recentIssues(workspaceId, reader, 5))
                    .extracting(recent -> recent.work().id())
                    .containsExactly(mine);
            assertThat(work.recentChanges(workspaceId, reader, 5))
                    .extracting(recent -> recent.work().id())
                    .containsExactly(change);
            assertThat(work.openChanges(workspaceId, reader, 5))
                    .extracting(open -> open.work().id())
                    .containsExactly(change);
            assertThat(work.change(workspaceId, reader, asked)).isEmpty();
        }
        assertThat(counts(withoutGrant)).isEqualTo(new ConversationUserCounts(1L, 0L, 0L, 1L, 0L, 0L, 0L, 0L, 0L));
        assertThat(counts(withGrant)).isEqualTo(new ConversationUserCounts(1L, 0L, 0L, 1L, 1L, 0L, 0L, 1L, 0L));
    }

    @Test
    void shouldShowWhatTheDeveloperDidSinceADay() {
        long issue = issue(1, me);
        long mine = pullRequest(3, me);
        long theirs = pullRequest(4, colleague);
        long given = review(theirs, me, "COMMENTED");
        line(theirs, given, thread(theirs, "UNRESOLVED"), me, "A sent word.");
        long draft = review(theirs, me, "PENDING");
        line(theirs, draft, thread(theirs, "UNRESOLVED"), me, "A word that nobody sent.");
        comment("issue_id", issue, me, "On my issue.");
        comment("pull_request_id", theirs, me, "On their change.");
        var since = Instant.now().minus(Duration.ofDays(1));

        var all = work.activity(workspaceId, withGrant, since, 5, 5);
        var own = work.activity(workspaceId, withoutGrant, since, 5, 5);

        assertThat(all.changes()).extracting(change -> change.id()).containsExactly(mine);
        assertThat(all.issues()).extracting(found -> found.id()).containsExactly(issue);
        assertThat(all.reviews()).extracting(review -> review.state()).containsExactly("COMMENTED");
        assertThat(all.inline()).extracting(word -> word.body()).containsExactly("A sent word.");
        assertThat(all.comments())
                .extracting(word -> word.body())
                .containsExactlyInAnyOrder("On my issue.", "On their change.");
        assertThat(all.commits()).isEmpty();
        assertThat(own.changes()).hasSize(1);
        assertThat(own.reviews()).isEmpty();
        assertThat(own.inline()).isEmpty();
        assertThat(own.comments()).extracting(word -> word.body()).containsExactly("On my issue.");
    }

    @Test
    void shouldReadAnIssueWithItsRelationsAndSayWhetherItsDiscussionIsWhole() {
        long issue = issue(1, me);
        long child = issue(2, colleague);
        long blocker = issue(3, colleague);
        long closing = pullRequest(4, me);
        assign(issue, colleague);
        comment("issue_id", issue, colleague, "One of two.");
        jdbc.update("UPDATE github.issue SET comments_count = 2, sub_issues_total = 1 WHERE id = ?", issue);
        jdbc.update("UPDATE github.issue SET parent_issue_id = ?, state = 'CLOSED' WHERE id = ?", issue, child);
        jdbc.update(
                "INSERT INTO github.issue_blocking (blocked_issue_id, blocking_issue_id) VALUES (?, ?)",
                issue,
                blocker);
        closes(closing, issue);

        var found = work.issue(workspaceId, withGrant, issue, LIMITS).orElseThrow();
        var alone = work.issue(workspaceId, withoutGrant, issue, LIMITS).orElseThrow();

        assertThat(found.assignees()).extracting(person -> person.id()).containsExactly(colleague);
        assertThat(found.comments()).extracting(word -> word.body()).containsExactly("One of two.");
        assertThat(found.discussionWhole()).isFalse();
        assertThat(found.subIssuesCompleted()).isEqualTo(1);
        assertThat(found.subIssues()).extracting(related -> related.id()).containsExactly(child);
        assertThat(found.blockedBy()).extracting(related -> related.id()).containsExactly(blocker);
        assertThat(found.closingChanges()).extracting(related -> related.id()).containsExactly(closing);
        assertThat(alone.subIssues()).isEmpty();
        assertThat(alone.blockedBy()).isEmpty();
        assertThat(alone.closingChanges()).hasSize(1);
        assertThat(work.issue(workspaceId, withGrant, child, LIMITS).isPresent())
                .as("an issue of a colleague that nobody assigned to the developer")
                .isFalse();

        comment("issue_id", issue, me, "Two of two.");
        jdbc.update("UPDATE github.issue SET sub_issues_total = 2 WHERE id = ?", issue);

        var whole = work.issue(workspaceId, withGrant, issue, LIMITS).orElseThrow();
        assertThat(whole.discussionWhole()).isTrue();
        assertThat(whole.subIssuesCompleted())
                .as("one of two sub-issues is not stored")
                .isNull();
    }

    @Test
    void shouldReadAChangeWithItsDiscussionAndStateNoNumberThatGitHubDidNotGive() {
        long change = pullRequest(3, me);
        long closed = issue(1, colleague);
        closes(change, closed);
        long sent = review(change, colleague, "CHANGES_REQUESTED");
        long draft = review(change, colleague, "PENDING");
        line(change, sent, thread(change, "UNRESOLVED"), colleague, "An open question.");
        line(change, sent, thread(change, "RESOLVED"), colleague, "A settled question.");
        line(change, draft, thread(change, "UNRESOLVED"), colleague, "A word that nobody sent.");
        comment("pull_request_id", change, colleague, "A general word.");
        jdbc.update(
                "INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)", change, colleague);

        var unread = work.change(workspaceId, withoutGrant, change).orElseThrow();
        assertThat(unread.commits()).isNull();
        assertThat(unread.changedFiles()).isNull();
        assertThat(unread.discussionWhole()).isFalse();
        assertThat(unread.merged()).isFalse();
        jdbc.update("""
                UPDATE github.pull_request SET read_whole_at = now(), discussion_read_whole = true, commits = 0,
                    changed_files = 0, state = 'CLOSED' WHERE id = ?
                """, change);
        var read = work.change(workspaceId, withoutGrant, change).orElseThrow();
        assertThat(read.commits()).isZero();
        assertThat(read.changedFiles()).isZero();
        assertThat(read.discussionWhole()).isTrue();
        assertThat(read.merged()).as("a closed pull request without a head").isNull();

        assertThat(work.latestReviews(withoutGrant, change, 5))
                .extracting(review -> review.state())
                .containsExactly("CHANGES_REQUESTED");
        assertThat(work.comments(change, 0, 5)).extracting(word -> word.body()).containsExactly("A general word.");
        assertThat(work.threadComments(withoutGrant, change, 0, 5))
                .extracting(word -> word.comment().body())
                .containsExactly("An open question.", "A settled question.");
        assertThat(work.closingIssues(workspaceId, withoutGrant, change, 5)).isEmpty();
        assertThat(work.closingIssues(workspaceId, withGrant, change, 5))
                .extracting(issue -> issue.work().id())
                .containsExactly(closed);
        var content = work.content(workspaceId, withoutGrant, change, 5, 5);
        assertThat(content.reviewers())
                .singleElement()
                .satisfies(asked -> assertThat(asked.awaited()).isTrue());
        assertThat(content.storedCommits()).isZero();
        assertThat(content.files()).isEmpty();
    }

    @Test
    void shouldShowNothingAfterTheWorkspaceStoppedTheRepository() {
        long issue = issue(1, me);
        assign(issue, me);
        long change = pullRequest(3, me);

        jdbc.update("DELETE FROM github.connected_repository WHERE workspace_id = ?", workspaceId);

        assertThat(work.assignedOpenIssues(workspaceId, withGrant)).isEmpty();
        assertThat(work.issue(workspaceId, withGrant, issue, LIMITS)).isEmpty();
        assertThat(work.change(workspaceId, withGrant, change)).isEmpty();
        assertThat(counts(withGrant)).isEqualTo(new ConversationUserCounts(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L));
    }

    @Test
    void shouldShowNoWorkThatGitHubDeleted() {
        long issue = issue(1, me);
        assign(issue, me);
        long change = pullRequest(3, me);
        comment("issue_id", issue, me, "On my issue.");
        jdbc.update("UPDATE github.issue SET deleted_at = now() WHERE id = ?", issue);
        jdbc.update("UPDATE github.pull_request SET deleted_at = now() WHERE id = ?", change);

        assertThat(work.assignedOpenIssues(workspaceId, withGrant)).isEmpty();
        assertThat(work.recentIssues(workspaceId, withGrant, 5)).isEmpty();
        assertThat(work.recentChanges(workspaceId, withGrant, 5)).isEmpty();
        assertThat(work.issue(workspaceId, withGrant, issue, LIMITS)).isEmpty();
        assertThat(work.change(workspaceId, withGrant, change)).isEmpty();
        assertThat(counts(withGrant)).isEqualTo(new ConversationUserCounts(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L));
    }

    @Test
    void shouldCountOpenThreadsWithAWordAMergeByItsTimeAndNoRequestOnADraft() {
        long change = pullRequest(3, me);
        long given = review(change, colleague, "COMMENTED");
        line(change, given, thread(change, "UNRESOLVED"), colleague, "Open.");
        line(change, given, thread(change, "RESOLVED"), colleague, "Resolved.");
        thread(change, "UNRESOLVED");
        for (int day : List.of(2, 9, 20))
            jdbc.update(
                    "UPDATE github.pull_request SET state = 'MERGED', merged_at = now() - make_interval(days => ?)"
                            + " WHERE id = ?",
                    day,
                    pullRequest(10 + day, me));
        long draft = pullRequest(4, colleague);
        jdbc.update("UPDATE github.pull_request SET draft = true WHERE id = ?", draft);
        jdbc.update("INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)", draft, me);

        assertThat(counts(withGrant)).isEqualTo(new ConversationUserCounts(1L, 1L, 1L, 0L, 0L, 0L, 1L, 0L, 1L));
        assertThat(work.pendingReviewRequests(workspaceId, withGrant)).isEmpty();
    }

    private ConversationUserCounts counts(Reader reader) {
        var now = Instant.now().plus(Duration.ofMinutes(1));
        return work.counts(workspaceId, reader, now.minus(Duration.ofDays(14)), now.minus(Duration.ofDays(7)), now);
    }

    private long issue(int number, long author) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.issue (id, native_id, provider_id, repository_id, number, title, state, is_locked,
                    author_id, created_at)
                VALUES (?, ?, ?, ?, ?, 'An issue', 'OPEN', false, ?, now())
                """, id, nativeId(), providerId, repository, number, author);
        return id;
    }

    private long pullRequest(int number, long author) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.pull_request (id, native_id, provider_id, repository_id, number, title, state,
                    is_locked, draft, merged, author_id, commits, changed_files, created_at)
                VALUES (?, ?, ?, ?, ?, 'A pull request', 'OPEN', false, false, false, ?, 0, 0, now())
                """, id, nativeId(), providerId, repository, number, author);
        return id;
    }

    private void assign(long issue, long user) {
        jdbc.update("INSERT INTO github.issue_assignee (issue_id, user_id) VALUES (?, ?)", issue, user);
    }

    private void closes(long change, long issue) {
        jdbc.update(
                "INSERT INTO github.pull_request_closing_issue (pull_request_id, issue_id) VALUES (?, ?)",
                change,
                issue);
    }

    private void comment(String on, long workId, long author, String body) {
        jdbc.update(
                "INSERT INTO github.comment (id, native_id, provider_id, " + on
                        + ", author_id, body, created_at) VALUES (?, ?, ?, ?, ?, ?, now())",
                id(),
                nativeId(),
                providerId,
                workId,
                author,
                body);
    }

    private long review(long change, long author, String state) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.review (id, native_id, provider_id, pull_request_id, author_id, state, is_dismissed,
                    submitted_at)
                VALUES (?, ?, ?, ?, ?, ?, false, CASE WHEN ? <> 'PENDING' THEN now() END)
                """, id, nativeId(), providerId, change, author, state, state);
        return id;
    }

    private long thread(long change, String state) {
        long id = id();
        jdbc.update("""
                INSERT INTO github.review_thread (id, native_id, provider_id, pull_request_id, state)
                VALUES (?, ?, ?, ?, ?)
                """, id, nativeId(), providerId, change, state);
        return id;
    }

    private void line(long change, long review, long thread, long author, String body) {
        jdbc.update("""
                INSERT INTO github.review_comment (id, native_id, provider_id, pull_request_id, review_id, thread_id,
                    author_id, body, line, original_line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 1, now())
                """, id(), nativeId(), providerId, change, review, thread, author, body);
    }

    private long user() {
        return Objects.requireNonNull(
                users.saveAndFlush(TestUserFactory.createUser(nativeId(), "person-" + UUID.randomUUID(), provider))
                        .getId());
    }

    private long id() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT nextval('public.tool_row_id_seq')", Long.class));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
