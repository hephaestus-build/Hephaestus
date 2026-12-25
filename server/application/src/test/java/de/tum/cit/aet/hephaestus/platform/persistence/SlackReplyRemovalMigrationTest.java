package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Each stored delete of a Slack answer becomes the removal on the row of that answer. */
@Tag("database")
class SlackReplyRemovalMigrationTest {
    private static final String CHANGELOG = "-feat-removal-of-a-slack-reply.xml";
    private static final String WAITING = "0f8fad5b-d9cb-469f-a165-000000000001";
    private static final String DONE = "0f8fad5b-d9cb-469f-a165-000000000002";
    private static final String KEPT = "0f8fad5b-d9cb-469f-a165-000000000003";
    private static final String ROWS = "SELECT to_jsonb(a)::text FROM agent_action a ORDER BY id";

    @Test
    void shouldPutEachDeleteOnTheRowOfItsAnswer() throws Exception {
        var database = before();
        delete(database, WAITING, "'ADMITTED'", "'NOTHING'");
        delete(database, DONE, "'DONE'", "'GONE'");
        // The post of the first answer ended and was not forgotten yet; the post of another question stays.
        post(database, WAITING, "'DONE'");
        post(database, KEPT, "'DONE'");

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws(' ', kind, idempotency_key, lane_key, delivery_key, state, wanted, seen)
                  FROM agent_action ORDER BY idempotency_key"""))
                .containsExactly(
                        removed(WAITING, "ADMITTED GONE UNKNOWN"),
                        removed(DONE, "DONE GONE GONE"),
                        "SLACK_POST slack_reply:" + KEPT + " slack_reply:" + KEPT + " v1:post:" + KEPT
                                + " DONE PRESENT PRESENT");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT payload::text FROM agent_action WHERE payload IS NOT NULL"))
                .containsExactly("""
                        {"reply": null, "turnId": null, "entryId": "%s", "removal": {"ts": "1700000000.000100", \
                        "team": "T1", "after": "1700000000.000100", "channel": "D9", "threadTs": null, \
                        "questionDeletedAt": "2026-12-24T08:00:00Z"}}""".formatted(WAITING));
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT tgenabled FROM pg_trigger WHERE tgname = 'agent_action_lifecycle'"))
                .containsExactly("O");
        assertThatThrownBy(() -> delete(database, UUID.randomUUID().toString(), "'ADMITTED'", "'NOTHING'"))
                .rootCause()
                .hasMessageContaining("ck_agent_action_kind");
    }

    @Test
    void shouldStopBeforeTheFirstChangeWhenThePostOfTheAnswerStillRuns() throws Exception {
        var database = before();
        delete(database, WAITING, "'ADMITTED'", "'NOTHING'");
        post(database, WAITING, "'ADMITTED'");
        var rows = PracticeMigrationFixture.column(database, ROWS);

        assertThatThrownBy(() -> upgrade(database))
                .rootCause()
                .hasMessageStartingWith("ERROR: agent_action holds a post that still runs");

        assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(rows);
    }

    private static String removed(String question, String facts) {
        String key = "slack_reply:" + question;
        return "SLACK_POST " + key + " " + key + " v1:delete:" + question + " " + facts;
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "slack_reply_removal_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (983102, 'removal-983102', 'Removal', 'removal-983102', 'ORG', 'ACTIVE')""");
        return database;
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void delete(TestDatabase database, String question, String state, String seen) {
        action(
                database,
                "'SLACK_ANSWER_DELETE', 'slack_answer_delete:" + question + "', 'v1:delete:" + question + "', " + state
                        + ", 'GONE', " + seen + ", '{\"locator\": \"slack:T1/D9/1700000000.000100?question=" + question
                        + "\", \"questionDeletedAt\": \"2026-12-24T08:00:00Z\"}'");
    }

    private static void post(TestDatabase database, String question, String state) {
        action(
                database,
                "'SLACK_POST', 'slack_reply:" + question + "', 'v1:post:" + question + "', " + state
                        + ", 'PRESENT', CASE WHEN " + state + " = 'DONE' THEN 'PRESENT' ELSE 'NOTHING' END, '{}'");
    }

    /** {@code facts}: kind, key, delivery key, state, wanted, seen and payload. An ended action has no payload. */
    private static void action(TestDatabase database, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, attempts, lease_epoch, ended_at,
                    stop_reason, wanted, seen)
                SELECT gen_random_uuid(), 983102, kind, key, key, delivery, CASE WHEN done THEN NULL ELSE payload::jsonb END,
                       3, now(), now(), now(), state, CASE WHEN done THEN 1 ELSE 0 END, CASE WHEN done THEN 1 ELSE 0 END,
                       CASE WHEN done THEN now() END, CASE WHEN done THEN 'COMPLETED' END, wanted, seen
                FROM (VALUES (%s)) AS fact (kind, key, delivery, state, wanted, seen, payload)
                CROSS JOIN LATERAL (SELECT state = 'DONE' AS done) AS ended""".formatted(facts));
    }
}
