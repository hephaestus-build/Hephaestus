package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The guard of server runs: a Mentor attempt links only a server answer or feedback run of its own workspace, and a
 * Mentor call names the run that its attempt links. An open call needs that run's live claim. Settlement, erasure and
 * the deletion of the run pass without one.
 */
@Tag("database")
class AgentRunServerGuardMigrationTest {
    private static final String CHANGELOG = "-cycle-a-server-runs.xml";
    private static final String CONTEXT = "prod";
    private static final long WORKSPACE = 981_300;

    private static final String ATTEMPT_LINK = "links a server answer or feedback run of its own workspace";
    private static final String CALL_LINK = "names the run that its attempt links";
    private static final String CALL_LEASE = "needs its run leased at its epoch, before its deadline";

    private static final String CALL = """
            INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt,
                run_id, lease_epoch, model_kind, funding_source, payer_account_id, call_state, cost_bound_usd,
                settle_after, occurred_at, started_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CHAT', ?, ?, ?, 1, now() + interval '1 minute', now(), now())
            """;

    @Test
    void shouldTieAttemptsAndCallsToTheirServerRunAndLetSettlementErasureAndDeletionPass() throws Exception {
        String name = "agent_run_server_guard_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        var jdbc = new JdbcTemplate(source);

        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            jdbc.update("""
                    INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                    VALUES (?, 'server-run-guard', 'Server run guard', 'server-run-guard', 'ORG', 'ACTIVE')
                    """, WORKSPACE);
            long account = Objects.requireNonNull(
                    jdbc.queryForObject("INSERT INTO account(display_name) VALUES ('Asker') RETURNING id", Long.class));
            UUID answer = serverRun(jdbc, null, "ANSWER", "place:" + UUID.randomUUID(), "{\"account\":0}");
            UUID feedback = serverRun(jdbc, WORKSPACE, "FEEDBACK", "review:" + UUID.randomUUID(), "{\"workspace\":0}");
            UUID sandbox = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key)
                    VALUES (?, ?, 'REVIEW', 'BATCH', ?)
                    """, sandbox, WORKSPACE, "review:" + UUID.randomUUID());

            // A personal attempt has no workspace, so it links only the personal answer.
            UUID personal = attempt(jdbc, account, null, answer);
            assertThatThrownBy(
                            () -> jdbc.update("UPDATE mentor_attempt SET run_id = ? WHERE id = ?", feedback, personal))
                    .hasMessageContaining(ATTEMPT_LINK);
            UUID shared = attempt(jdbc, account, WORKSPACE, null);
            assertThatThrownBy(() -> jdbc.update("UPDATE mentor_attempt SET run_id = ? WHERE id = ?", sandbox, shared))
                    .as("a sandbox run is never an attempt's run")
                    .hasMessageContaining(ATTEMPT_LINK);
            assertThat(jdbc.update("UPDATE mentor_attempt SET run_id = ? WHERE id = ?", feedback, shared))
                    .isOne();

            // A call names its attempt's run, in its attempt's workspace.
            UUID personalCall = UUID.randomUUID();
            assertThat(call(jdbc, personalCall, null, "PERSONAL_CONVERSATION", personal, answer, 2, account, "OPEN"))
                    .isOne();
            assertThatThrownBy(() -> call(
                            jdbc,
                            UUID.randomUUID(),
                            null,
                            "PERSONAL_CONVERSATION",
                            personal,
                            feedback,
                            2,
                            account,
                            "OPEN"))
                    .hasMessageContaining(CALL_LINK);
            assertThatThrownBy(() -> call(
                            jdbc, UUID.randomUUID(), WORKSPACE, "MENTOR_ATTEMPT", personal, feedback, 2, null, "OPEN"))
                    .as("the workspaces of the call, the attempt and the run agree, also when one has none")
                    .hasMessageContaining(CALL_LINK);
            UUID sharedCall = UUID.randomUUID();
            assertThat(call(jdbc, sharedCall, WORKSPACE, "MENTOR_ATTEMPT", shared, feedback, 2, null, "OPEN"))
                    .isOne();
            UUID unlinked = serverRun(jdbc, WORKSPACE, "FEEDBACK", "review:" + UUID.randomUUID(), "{\"workspace\":0}");
            assertThatThrownBy(() ->
                            jdbc.update("UPDATE llm_usage_event SET run_id = ? WHERE id = ?", unlinked, sharedCall))
                    .as("a relink names the attempt's run too")
                    .hasMessageContaining(CALL_LINK);

            // An open call needs the run's live claim at its epoch, before the run's deadline.
            assertThatThrownBy(() -> call(
                            jdbc, UUID.randomUUID(), WORKSPACE, "MENTOR_ATTEMPT", shared, feedback, 1, null, "OPEN"))
                    .as("an earlier claim's epoch")
                    .hasMessageContaining(CALL_LEASE);
            jdbc.update("UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", answer);
            assertThatThrownBy(() -> call(
                            jdbc,
                            UUID.randomUUID(),
                            null,
                            "PERSONAL_CONVERSATION",
                            personal,
                            answer,
                            2,
                            account,
                            "OPEN"))
                    .as("an expired lease")
                    .hasMessageContaining(CALL_LEASE);
            assertThat(call(
                            jdbc,
                            UUID.randomUUID(),
                            null,
                            "PERSONAL_CONVERSATION",
                            personal,
                            answer,
                            2,
                            account,
                            "ENDED"))
                    .as("a call that the claim admitted may still report its cost")
                    .isOne();
            jdbc.update("UPDATE agent_run SET deadline = now() - interval '1 second' WHERE id = ?", feedback);
            assertThatThrownBy(() -> call(
                            jdbc, UUID.randomUUID(), WORKSPACE, "MENTOR_ATTEMPT", shared, feedback, 2, null, "OPEN"))
                    .as("a passed deadline")
                    .hasMessageContaining(CALL_LEASE);

            // Settlement and erasure keep the run and pass without a live claim.
            String settle = """
                    UPDATE llm_usage_event SET call_state = 'SETTLED', measurement_verification = 'UNVERIFIABLE',
                        pricing_state = 'UNPRICED', cost_usd = NULL, unreported_calls = 1
                    WHERE id = ?
                    """;
            assertThat(jdbc.update(settle, personalCall)).isOne();
            assertThat(jdbc.update(settle, sharedCall)).isOne();
            assertThat(jdbc.update(
                            "UPDATE llm_usage_event SET source_id = NULL, payer_account_id = NULL WHERE id = ?",
                            personalCall))
                    .isOne();
            assertThat(jdbc.update("UPDATE llm_usage_event SET source_id = gen_random_uuid() WHERE id = ?", sharedCall))
                    .isOne();

            // Deleting a run unlinks its attempt and its calls.
            assertThat(jdbc.update("DELETE FROM agent_run WHERE id = ?", feedback))
                    .isOne();
            assertThat(jdbc.queryForObject("SELECT run_id FROM mentor_attempt WHERE id = ?", UUID.class, shared))
                    .isNull();
            assertThat(jdbc.queryForObject("SELECT run_id FROM llm_usage_event WHERE id = ?", UUID.class, sharedCall))
                    .isNull();

            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(jdbc.update("UPDATE mentor_attempt SET run_id = ? WHERE id = ?", sandbox, shared))
                    .as("the rollback removes the guard")
                    .isOne();
        }
    }

    @Test
    void shouldKeepWorkspaceOwnersAndRequireAnImmutableAccountForPersonalAnswers() throws Exception {
        String changelog = "-feat-personal-run-owner.xml";
        String name = "agent_run_owner_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, changelog);
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (?, 'run-owner', 'Run owner', 'run-owner', 'ORG', 'ACTIVE')
                """, WORKSPACE);
        UUID shared = serverRun(jdbc, WORKSPACE, "ANSWER", "answer:shared", "{\"workspace\":0}");
        UUID draft = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_run(id, kind, band, concurrency_key, deadline)
                VALUES (?, 'DRAFT_REPORT', 'BACKGROUND', ?, now() + interval '1 hour')
                """, draft, "draft:" + UUID.randomUUID() + ":1");
        UUID orphan = serverRun(jdbc, null, "ANSWER", "place:" + UUID.randomUUID(), "{\"account\":0}");
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, changelog))
                    .hasStackTraceContaining("A run without a workspace has no account");
            jdbc.update("DELETE FROM agent_run WHERE id = ?", orphan);
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, changelog);
            assertThat(jdbc.queryForObject("SELECT workspace_id FROM agent_run WHERE id = ?", Long.class, shared))
                    .isEqualTo(WORKSPACE);
            assertThat(jdbc.queryForObject(
                            "SELECT account_id IS NULL AND workspace_id IS NULL FROM agent_run WHERE id = ?",
                            Boolean.class,
                            draft))
                    .isTrue();
            long account = Objects.requireNonNull(
                    jdbc.queryForObject("INSERT INTO account(display_name) VALUES ('Asker') RETURNING id", Long.class));
            long other = Objects.requireNonNull(jdbc.queryForObject(
                    "INSERT INTO account(display_name) VALUES ('Reader') RETURNING id", Long.class));
            assertThatThrownBy(() -> serverRun(jdbc, null, "ANSWER", "place:" + UUID.randomUUID(), "{\"account\":0}"))
                    .hasMessageContaining("ck_agent_run_account");
            assertThatThrownBy(() -> jdbc.update("UPDATE agent_run SET account_id = ? WHERE id = ?", account, shared))
                    .hasMessageContaining("ck_agent_run_account");
            assertThatThrownBy(() -> jdbc.update("UPDATE agent_run SET account_id = ? WHERE id = ?", account, draft))
                    .hasMessageContaining("ck_agent_run_account");
            assertThatThrownBy(() -> serverRun(jdbc, null, "FEEDBACK", "place:" + UUID.randomUUID(), "{\"account\":0}"))
                    .hasMessageContaining("ck_agent_run_account");
            UUID answer = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO agent_run(id, account_id, holder, kind, band, concurrency_key, deadline, authorization_stamp,
                        state, started_at, lease_epoch, leased_until)
                    VALUES (?, ?, 'SERVER', 'ANSWER', 'INTERACTIVE', ?, now() + interval '1 hour', '{"account":0}',
                        'LEASED', now(), 2, now() + interval '1 minute')
                    """, answer, account, "place:" + UUID.randomUUID());
            assertThatThrownBy(() -> jdbc.update("UPDATE agent_run SET account_id = ? WHERE id = ?", other, answer))
                    .hasMessageContaining("A run keeps its account");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM account WHERE id = ?", account))
                    .hasMessageContaining("sfk_agent_run_account");
            UUID personal = attempt(jdbc, account, null, answer);
            assertThatThrownBy(() -> call(
                            jdbc, UUID.randomUUID(), null, "PERSONAL_CONVERSATION", personal, answer, 2, other, "OPEN"))
                    .hasMessageContaining("sfk_llm_usage_event_account_run");
            UUID paid = UUID.randomUUID();
            assertThat(call(jdbc, paid, null, "PERSONAL_CONVERSATION", personal, answer, 2, account, "OPEN"))
                    .isOne();
            assertThatThrownBy(() ->
                            jdbc.update("UPDATE llm_usage_event SET payer_account_id = ? WHERE id = ?", other, paid))
                    .hasMessageContaining("sfk_llm_usage_event_account_run");
            assertThatThrownBy(() -> call(
                            jdbc, UUID.randomUUID(), null, "PERSONAL_CONVERSATION", personal, answer, 2, null, "ENDED"))
                    .hasMessageContaining("ck_llm_usage_personal_run_payer");
            jdbc.update("DELETE FROM agent_run WHERE id = ?", answer);
            assertThat(jdbc.queryForObject(
                            "SELECT payer_account_id FROM llm_usage_event WHERE id = ?", Long.class, paid))
                    .isEqualTo(account);
            assertThat(jdbc.queryForObject("SELECT run_id FROM llm_usage_event WHERE id = ?", UUID.class, paid))
                    .isNull();
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, changelog);
            assertThat(jdbc.queryForObject("SELECT workspace_id FROM agent_run WHERE id = ?", Long.class, shared))
                    .isEqualTo(WORKSPACE);
        }
    }

    private static UUID serverRun(
            JdbcTemplate jdbc, @Nullable Long workspace, String kind, String subject, String stamp) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_run(id, workspace_id, holder, kind, band, concurrency_key, deadline,
                    authorization_stamp, state, started_at, lease_epoch, leased_until)
                VALUES (?, ?, 'SERVER', ?, 'INTERACTIVE', ?, now() + interval '1 hour', CAST(? AS jsonb),
                    'LEASED', now(), 2, now() + interval '1 minute')
                """, id, workspace, kind, subject, stamp);
        return id;
    }

    /** A personal attempt of a review request; it names a workspace when it works for one. */
    private static UUID attempt(JdbcTemplate jdbc, long account, @Nullable Long workspace, @Nullable UUID run) {
        Long item = jdbc.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, WORKSPACE, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                    audience)
                VALUES (?, ?, ?, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, WORKSPACE, item);
        UUID request = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'RUNNING', now(), now() + interval '2 hours', 'PERSONAL')
                """, request, account, UUID.randomUUID(), review, WORKSPACE);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, workspace_id, run_id)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), 'PERSONAL',
                    ?, ?)
                """, id, account, request, workspace, run);
        return id;
    }

    private static int call(
            JdbcTemplate jdbc,
            UUID id,
            @Nullable Long workspace,
            String sourceType,
            UUID attempt,
            UUID run,
            int epoch,
            @Nullable Long payer,
            String state) {
        return jdbc.update(
                CALL,
                id,
                workspace,
                sourceType,
                sourceType,
                attempt,
                epoch,
                run,
                epoch,
                workspace == null ? "INSTANCE" : "WORKSPACE",
                payer,
                state);
    }
}
