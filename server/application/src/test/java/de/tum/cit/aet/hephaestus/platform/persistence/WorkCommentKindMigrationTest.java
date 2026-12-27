package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The comments on the work of the previous release get one kind and an operation, and keep everything else. */
@Tag("database")
class WorkCommentKindMigrationTest {
    private static final String CHANGELOG = "-refactor-one-kind-for-comments-on-the-work.xml";
    private static final String PER_KIND =
            "SELECT kind || ' ' || state || ' ' || count(*) FROM agent_action GROUP BY kind, state ORDER BY 1";
    private static final String ROWS = "SELECT to_jsonb(a)::text FROM agent_action a ORDER BY id";
    private static final String KEPT =
            "SELECT (to_jsonb(a) - 'kind' - 'operation')::text FROM agent_action a ORDER BY id";
    private static final String TRIGGER = "SELECT tgenabled FROM pg_trigger WHERE tgname = 'agent_action_lifecycle'";

    @Test
    void shouldChangeOnlyTheKindAndTheOperationOfACommentOnTheWork() throws Exception {
        var database = before();
        // Every kind in every state that a stopped server can leave.
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.seed.sql"));
        PracticeMigrationFixture.execute(database, file("work-comment-kind.seed.sql"));
        comment(database, "DELIVER_FEEDBACK", "unproven:POST", "'UNCERTAIN', now(), NULL, NULL");
        comment(database, "EDIT_FEEDBACK", "found:EDIT", "'UNCERTAIN', now(), NULL, 'FOUND'");
        comment(database, "DELIVER_FEEDBACK", "checks:POST", "'ADMITTED', NULL, 'PENDING', NULL");
        comment(database, "DELIVER_FEEDBACK", "checks:READBACK", "'EXECUTING', now(), 'PENDING', NULL");
        comment(database, "EDIT_FEEDBACK", "repeats:EDIT", "'ADMITTED', NULL, 'REPEATS', NULL");
        comment(database, "RETRACT_FEEDBACK", "repeats:RETRACT", "'ADMITTED', NULL, 'REPEATS', NULL");
        // The kind decides, not the end of the key.
        comment(database, "EDIT_FEEDBACK", "edit:POST", "'ADMITTED', NULL, NULL, NULL");
        var others = PracticeMigrationFixture.column(
                database,
                "SELECT to_jsonb(a)::text FROM agent_action a"
                        + " WHERE kind NOT IN ('DELIVER_FEEDBACK', 'EDIT_FEEDBACK', 'RETRACT_FEEDBACK') ORDER BY id");
        var kept = PracticeMigrationFixture.column(database, KEPT);

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, KEPT)).isEqualTo(kept);
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT (to_jsonb(a) - 'operation')::text FROM agent_action a"
                                + " WHERE operation IS NULL ORDER BY id"))
                .as("the other kinds")
                .isEqualTo(others);
        PracticeMigrationFixture.execute(database, file("work-comment-kind.expect.sql"));
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.expect.sql"));
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT idempotency_key || ' ' || kind || ' ' || operation FROM agent_action
                WHERE workspace_id = 983111 ORDER BY 1"""))
                .containsExactly(
                        "checks:POST WORK_COMMENT POST",
                        "checks:READBACK WORK_COMMENT READBACK",
                        "edit:POST WORK_COMMENT EDIT",
                        "found:EDIT WORK_COMMENT EDIT",
                        "repeats:EDIT WORK_COMMENT EDIT",
                        "repeats:RETRACT WORK_COMMENT RETRACT",
                        "unproven:POST WORK_COMMENT POST");
        assertThat(PracticeMigrationFixture.column(database, TRIGGER))
                .as("the guard of the actions is on again")
                .containsExactly("O");
    }

    @Test
    void shouldKeepTheOperationAndLetOnlyAnUnprovenPostOrEditTakeItsProof() throws Exception {
        var database = before();
        comment(database, "DELIVER_FEEDBACK", "post:POST", "'UNCERTAIN', now(), NULL, NULL");
        comment(database, "RETRACT_FEEDBACK", "removal:RETRACT", "'UNCERTAIN', now(), NULL, NULL");
        comment(database, "DELIVER_FEEDBACK", "waits:POST", "'ADMITTED', NULL, NULL, NULL");
        upgrade(database);
        String proof = "UPDATE agent_action SET uncertainty_resolution = 'FOUND' WHERE idempotency_key = ";

        PracticeMigrationFixture.execute(database, proof + "'post:POST'");

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, proof + "'removal:RETRACT'"))
                .hasMessageContaining("only an unresolved work copy accepts a resolution");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE agent_action SET operation = 'EDIT' WHERE idempotency_key = 'waits:POST'"))
                .hasMessageContaining("an action identity is immutable");
        for (String wrong : new String[] {"'DELIVER_FEEDBACK', NULL", "'WORK_COMMENT', NULL", "'SLACK_JOIN', 'POST'"})
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                    INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key,
                        state, payload, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                    VALUES (gen_random_uuid(), 983111, %s, 'wrong', 'wrong', 'v0:wrong', 'ADMITTED', '{}', 3, now(),
                        now(), now(), 'PRESENT', 'NOTHING')""".formatted(wrong)))
                    .as(wrong)
                    .hasMessageContaining("violates check constraint");
    }

    @Test
    void shouldStopAndChangeNothingWhenAnActionGetsAnotherOperation() throws Exception {
        var database = before();
        comment(database, "EDIT_FEEDBACK", "edit:EDIT", "'DONE', now(), NULL, NULL");
        PracticeMigrationFixture.execute(database, """
                CREATE FUNCTION test_another_operation() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN NEW := jsonb_populate_record(NEW, '{"operation": "RETRACT"}'); RETURN NEW; END $$;
                CREATE TRIGGER test_another_operation BEFORE UPDATE ON agent_action
                    FOR EACH ROW EXECUTE FUNCTION test_another_operation()""");
        var rows = PracticeMigrationFixture.column(database, ROWS);
        var counts = PracticeMigrationFixture.column(database, PER_KIND);

        // The outer exceptions quote the whole statement, with this message in it.
        assertThatThrownBy(() -> upgrade(database))
                .rootCause()
                .hasMessageStartingWith("ERROR: The number of actions of a kind changed during the conversion.");

        assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(rows);
        assertThat(PracticeMigrationFixture.column(database, PER_KIND)).isEqualTo(counts);
        assertThat(PracticeMigrationFixture.column(database, TRIGGER)).containsExactly("O");
    }

    @Test
    void shouldNameTheBackupInsteadOfARollback() throws Exception {
        var database = before();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
        }
    }

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a later
     * release before this change set, and a release that already has it. Each rollout runs the migration again, and the
     * second run changes no row.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldGiveTheSeededRowsTheirExpectedDisposition(String release) throws Exception {
        String name = "work_comment_seed_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, file("work-comment-kind.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, file("work-comment-kind.expect.sql"));
        var rows = PracticeMigrationFixture.column(owner, ROWS);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(owner, ROWS)).isNotEmpty().isEqualTo(rows);
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "work_comment_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        return database;
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    /** {@code facts}: state, write_started_at, restore_outcome and uncertainty_resolution of the stored comment. */
    private static void comment(TestDatabase database, String kind, String key, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                SELECT 983111, 'comment-983111', 'Comment', 'comment-983111', 'ORG', 'ACTIVE'
                WHERE NOT EXISTS (SELECT FROM workspace WHERE id = 983111);
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, write_started_at, restore_outcome,
                    uncertainty_resolution, attempts, lease_epoch, leased_until, restore_barrier_at, stop_reason,
                    ended_at, wanted, seen)
                SELECT gen_random_uuid(), 983111, '%1$s', 'work-target:%2$s', '%2$s', 'v0:%2$s',
                       CASE WHEN NOT ended THEN '{}'::jsonb END, 3, now(), now(), now(), state, started::timestamptz,
                       outcome, resolution, CASE WHEN state = 'ADMITTED' THEN 0 ELSE 1 END,
                       CASE WHEN state = 'ADMITTED' THEN 0 ELSE 1 END, CASE WHEN state = 'EXECUTING' THEN now() END,
                       CASE WHEN outcome IS NOT NULL THEN now() END,
                       CASE state WHEN 'DONE' THEN 'COMPLETED' WHEN 'UNCERTAIN' THEN 'WRITE_UNCONFIRMED' END,
                       CASE WHEN ended THEN now() END, 'PRESENT',
                       CASE WHEN state = 'DONE' THEN 'PRESENT' WHEN started IS NULL THEN 'NOTHING' ELSE 'UNKNOWN' END
                FROM (VALUES (%3$s)) AS fact (state, started, outcome, resolution)
                CROSS JOIN LATERAL (SELECT state IN ('DONE', 'UNCERTAIN') AS ended) AS stored;
                """.formatted(kind, key, facts));
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                WorkCommentKindMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
