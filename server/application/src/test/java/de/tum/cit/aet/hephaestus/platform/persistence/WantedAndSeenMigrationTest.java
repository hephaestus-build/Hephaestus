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

/** The actions of the previous release keep everything they had, and say what they want and what was seen. */
@Tag("database")
class WantedAndSeenMigrationTest {
    private static final String CHANGELOG = "-feat-one-table-of-messages.xml";
    private static final String PER_KIND =
            "SELECT kind || ' ' || state || ' ' || count(*) FROM agent_action GROUP BY kind, state ORDER BY 1";
    private static final String ROWS =
            "SELECT (to_jsonb(a) - 'wanted' - 'wanted_revision' - 'seen')::text FROM agent_action a ORDER BY id";

    @Test
    void shouldChangeNothingElseOfAnyAction() throws Exception {
        var database = before();
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.seed.sql"));
        // The kinds that the starting schema of the seed does not have.
        action(database, "REVIEW_COMMAND_REPLY", "reply", "'EXECUTING', now(), NULL");
        action(database, "SLACK_ANSWER_DELETE", "answer-delete", "'ADMITTED', NULL, NULL");
        action(database, "SLACK_NOTICE", "held", "'ADMITTED', NULL, 'PENDING'");
        action(database, "SLACK_NOTICE", "held-started", "'EXECUTING', now(), 'PENDING'");
        var counts = PracticeMigrationFixture.column(database, PER_KIND);
        var rows = PracticeMigrationFixture.column(database, ROWS);

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, PER_KIND)).isEqualTo(counts);
        assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(rows);
        PracticeMigrationFixture.execute(database, file("wanted-and-seen.expect.sql"));
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT lane_key || ' ' || wanted || ' ' || wanted_revision || ' ' || seen FROM agent_action
                WHERE lane_key NOT LIKE '%wanted-and-seen:%' ORDER BY 1"""))
                .containsExactly(
                        "answer-delete GONE 1 NOTHING",
                        "held PRESENT 1 NOTHING",
                        "held-started PRESENT 1 UNKNOWN",
                        "reply PRESENT 1 UNKNOWN");
    }

    @Test
    void shouldStopBeforeTheFirstChangeWhenAnActionIsProposed() throws Exception {
        var database = before();
        action(database, "SLACK_NOTICE", "proposed", "'PROPOSED', NULL, NULL");
        var rows = PracticeMigrationFixture.column(database, ROWS);

        // The outer exceptions quote the whole statement, with this message in it.
        assertThatThrownBy(() -> upgrade(database))
                .rootCause()
                .hasMessageStartingWith("ERROR: agent_action holds a proposed action");

        assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(rows);
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT attname FROM pg_attribute WHERE attrelid = 'agent_action'::regclass"
                                + " AND attname IN ('wanted', 'wanted_revision', 'seen') AND NOT attisdropped"))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT tgenabled FROM pg_trigger WHERE tgname = 'agent_action_lifecycle'"))
                .containsExactly("O");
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
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a later release
     * before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldGiveTheSeededRowsTheirExpectedDisposition(String release) throws Exception {
        String name = "wanted_and_seen_seed_" + UUID.randomUUID().toString().replace("-", "");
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
        PracticeMigrationFixture.execute(owner, file("wanted-and-seen.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, file("wanted-and-seen.expect.sql"));
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "wanted_and_seen_" + UUID.randomUUID().toString().replace("-", ""));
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

    /** {@code facts}: state, write_started_at and restore_outcome of the action in its own lane. */
    private static void action(TestDatabase database, String kind, String lane, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                SELECT 983101, 'wanted-983101', 'Wanted', 'wanted-983101', 'ORG', 'ACTIVE'
                WHERE NOT EXISTS (SELECT FROM workspace WHERE id = 983101);
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, write_started_at, restore_outcome,
                    attempts, lease_epoch, leased_until, restore_barrier_at)
                SELECT gen_random_uuid(), 983101, '%1$s', '%2$s', '%2$s', 'v0:%2$s', '{}', 3, now(), now(), now(),
                       state, started::timestamptz, outcome, CASE WHEN executing THEN 1 ELSE 0 END,
                       CASE WHEN executing THEN 1 ELSE 0 END, CASE WHEN executing THEN now() END,
                       CASE WHEN outcome IS NOT NULL THEN now() END
                FROM (VALUES (%3$s)) AS fact (state, started, outcome)
                CROSS JOIN LATERAL (SELECT state = 'EXECUTING' AS executing) AS lease;
                """.formatted(kind, lane, facts));
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                WantedAndSeenMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
