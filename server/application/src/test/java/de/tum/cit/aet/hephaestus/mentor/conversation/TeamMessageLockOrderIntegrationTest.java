package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The team redaction lock orders the redaction of team messages with their writers (ADR 0165). A redaction takes it
 * before its first message lock, and only when a mentor message with content rests on what is going. Each race runs in two database sessions.
 */
class TeamMessageLockOrderIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    private static final String KEY = "hashtextextended('team-redaction', 0)";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TeamPlacePosts posts;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WebTestClient web;

    /** A member of the team who submits the versions, so that the author's erasure does not also end them. */
    private long classmate;

    @BeforeEach
    void addAClassmate() {
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
    }

    @Test
    void shouldTakeNoLockWhenNoMessageWithContentRestsOnWhatGoes() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID redacted = feedbackOn(seen, "RESULT", seen.result());
        redact(redacted);

        try (var remover = session();
                var other = session()) {
            end(remover, seen.version());
            execute(remover, "DELETE FROM result WHERE id = '" + seen.result() + "'");

            assertThat(free(other)).isTrue();
            remover.commit();
        }
    }

    @Test
    void shouldHoldTheLockBeforeItLocksAMessageThatRestsOnAnEndedVersion() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID answer = feedbackOn(seen, "RESULT", seen.result());

        try (var holder = lockHolder();
                var remover = session()) {
            var ending = CompletableFuture.runAsync(() -> run(() -> end(remover, seen.version())));

            awaitWaitingForTheLock();
            assertUnlocked(answer);
            holder.commit();
            ending.get(10, TimeUnit.SECONDS);
            remover.commit();
        }
        assertRedacted(answer);
    }

    @Test
    void shouldPostWhileTheLockIsHeld() throws Exception {
        var seen = teamProblem(place, team, classmate);

        try (var holder = lockHolder()) {
            var posting = CompletableFuture.supplyAsync(() -> post(feedback(seen)));
            assertThat(posting.get(8, TimeUnit.SECONDS)).isInstanceOf(TeamPostResult.Written.class);
            holder.rollback();
        }
    }

    @Test
    void shouldRefuseAPurgeThatMeetsAHeldLockBeforeItDeletesADiscussion() throws Exception {
        UUID message = insert(composed());

        try (var holder = lockHolder()) {
            assertThatThrownBy(() -> lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug()))
                    .isInstanceOf(ConcurrencyFailureException.class);
            holder.rollback();
        }
        assertThat(row(message)).containsEntry("body", "Look at the label");

        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());
        assertThat(count("workspace_id", place.id())).isZero();
    }

    @Test
    void shouldLetAPurgeWaitForAPostThatHoldsTheWorkspace() throws Exception {
        var seen = teamProblem(place, team, classmate);
        // The caller of a post holds the workspace row before every other lock.
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> {
            holdWorkspace();
            posts.post(feedback(seen));
        });

        var purge = CompletableFuture.runAsync(
                () -> lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug()));

        holding.commitAfter(purge, () -> assertThat(purge).isNotDone());
        purge.get(30, TimeUnit.SECONDS);
        assertThat(count("workspace_id", place.id())).isZero();
    }

    @Test
    void shouldLetAPostWaitForAPurgeBeforeItLocksAnything() throws Exception {
        var seen = teamProblem(place, team, classmate);

        try (var blocker = session()) {
            // The purge holds the workspace row and waits for this result.
            execute(blocker, "SELECT 1 FROM result WHERE id = '" + seen.result() + "' FOR UPDATE");
            var purge = CompletableFuture.runAsync(
                    () -> lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug()));
            awaitWaitingFor("%FROM result%FOR UPDATE%");
            var posting = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
                holdWorkspace();
                posts.post(feedback(seen));
            }));
            awaitWaitingFor("%FROM workspace%FOR SHARE%");
            blocker.rollback();

            purge.get(30, TimeUnit.SECONDS);
            // The purge took the discussion and its team, so the post finds neither.
            assertThatThrownBy(() -> posting.get(30, TimeUnit.SECONDS)).hasCauseInstanceOf(RuntimeException.class);
        }
        assertThat(count("workspace_id", place.id())).isZero();
    }

    /** K1, K2: a leave ends no version, so it redacts nothing and never waits for the lock. */
    @Test
    void shouldLetAMemberLeaveWhileTheLockStaysHeldAndKeepTheirWork() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID answer = feedbackOn(seen, "RESULT", seen.result());

        assertSuccessWithoutTheLock(answer, classmate, "/workspaces/{slug}/members/me");
        assertThat(versionState(seen.version())).isEqualTo("AVAILABLE");
    }

    /** K1, K2: a removal by staff ends no version, so it redacts nothing and never waits for the lock. */
    @Test
    void shouldLetStaffRemoveAMemberWhileTheLockStaysHeldAndKeepTheirWork() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID answer = feedbackOn(seen, "RESULT", seen.result());
        long admin = member(WorkspaceRole.ADMIN);

        assertSuccessWithoutTheLock(answer, admin, "/workspaces/{slug}/members/" + classmate);
        assertThat(versionState(seen.version())).isEqualTo("AVAILABLE");
    }

    @Test
    void shouldAnswerAWorkspaceDeletionWithARetryableConflictWhileTheLockStaysHeld() throws Exception {
        var seen = teamProblem(place, team, classmate);
        UUID answer = feedbackOn(seen, "RESULT", seen.result());
        long owner = member(WorkspaceRole.OWNER);

        assertAcceptedThenSuccess(answer, owner, "/workspaces/{slug}");
        assertThat(count("workspace_id", place.id())).isZero();
    }

    /**
     * The request answers 202 and erases nothing while another session holds the lock. The deletion stays recorded, so
     * Hephaestus finishes it, and a new request succeeds afterwards.
     */
    private void assertAcceptedThenSuccess(UUID answer, long caller, String path) throws SQLException {
        try (var holder = lockHolder()) {
            delete(caller, path).expectStatus().isAccepted().expectBody(Void.class);
            holder.rollback();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT deletion_requested_at IS NOT NULL FROM workspace WHERE id = ?",
                        Boolean.class,
                        place.id()))
                .isTrue();
        assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM config_audit_event
                        WHERE workspace_id = ? AND actor_account_id = ? AND new_value LIKE '%deletionRequestedAt%'
                        """, Long.class, place.id(), caller))
                .as("the audit trail names the owner, because the job ends the deletion without them")
                .isOne();
        assertThat(row(answer)).containsEntry("redacted_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, classmate))
                .isOne();

        delete(caller, path).expectStatus().isNoContent().expectBody(Void.class);
    }

    /** The request succeeds while another session holds the lock, and the answer on the member's work stands. */
    private void assertSuccessWithoutTheLock(UUID answer, long caller, String path) throws SQLException {
        try (var holder = lockHolder()) {
            delete(caller, path).expectStatus().isNoContent().expectBody(Void.class);
            holder.rollback();
        }
        assertThat(row(answer)).containsEntry("redacted_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, classmate))
                .isZero();
    }

    private WebTestClient.ResponseSpec delete(long caller, String path) {
        return web.delete()
                .uri(path, place.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + caller))
                .exchange();
    }

    private long member(WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(place.workspace(), id, role);
        return id;
    }

    private void holdWorkspace() {
        jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR SHARE", place.id());
    }

    private String versionState(UUID version) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, version));
    }

    private TeamPost feedback(Chosen seen) {
        return new TeamPost(
                place.id(),
                team,
                seen.review(),
                UUID.randomUUID(),
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Look at the label"),
                List.of(
                        source(0, TeamMessageSourceKind.RESULT, seen.result(), true),
                        source(1, TeamMessageSourceKind.VERSION, seen.version(), false)));
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, UUID id, boolean cited) {
        return new TeamPost.Source(ordinal, kind, id, "1", Instant.now(), cited, null);
    }

    private TeamPostResult post(TeamPost post) {
        return Objects.requireNonNull(transactions.execute(status -> posts.post(post)));
    }

    private void assertRedacted(UUID message) {
        assertThat(row(message)).containsEntry("body", null).doesNotContainEntry("redacted_at", null);
    }

    /** Fails if another session holds a lock on the message that conflicts with a change of it. */
    private void assertUnlocked(UUID message) {
        assertThat(jdbc.queryForList("SELECT id FROM team_message WHERE id = ? FOR NO KEY UPDATE NOWAIT", message))
                .hasSize(1);
    }

    private Connection session() throws SQLException {
        var session = dataSource.getConnection();
        session.setAutoCommit(false);
        return session;
    }

    private Connection lockHolder() throws SQLException {
        var holder = session();
        execute(holder, "SELECT public.lock_team_redaction()");
        return holder;
    }

    /** Whether another session could take the lock now; a taken probe lock ends with that session's rollback. */
    private boolean free(Connection other) throws SQLException {
        try (var statement = other.createStatement();
                var result = statement.executeQuery("SELECT pg_try_advisory_xact_lock(" + KEY + ")")) {
            result.next();
            return result.getBoolean(1);
        } finally {
            other.rollback();
        }
    }

    private void awaitWaitingForTheLock() {
        await().atMost(Duration.ofSeconds(8))
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                        + " AND wait_event = 'advisory'",
                                Long.class))
                        == 1);
    }

    private void awaitWaitingFor(String query) {
        await().atMost(Duration.ofSeconds(8))
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                        + " AND query ILIKE ?",
                                Long.class,
                                query))
                        == 1);
    }

    private static void end(Connection session, UUID version) throws SQLException {
        execute(session, "UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = '" + version + "'");
    }

    private static void execute(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement()) {
            statement.execute(sql);
        }
    }

    private interface SqlWork {
        void run() throws SQLException;
    }

    private static void run(SqlWork work) {
        try {
            work.run();
        } catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
