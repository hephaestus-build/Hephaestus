package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class SlackAnswerMigrationTest {
    private static final String CHANGELOG = "-refactor-one-slack-adapter.xml";

    @Test
    void shouldReserveTheSecondPostForAnswersThatHadNoAttemptBeforeTheUpgrade() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "slack_answer_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (983101, 'answers-983101', 'Answers', 'answers-983101', 'ORG', 'ACTIVE');
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, write_started_at, attempts,
                    lease_epoch, leased_until, wanted, seen)
                SELECT gen_random_uuid(), 983101, 'SLACK_POST', lane, lane, 'slack:v1:' || lane,
                       jsonb_build_object('reply', jsonb_build_object('kind', reply_kind), 'turnId', gen_random_uuid()),
                       3, now(), now(), now(), state,
                       CASE WHEN marked THEN now() END, epoch, epoch, CASE WHEN state = 'EXECUTING' THEN now() END,
                       'PRESENT', CASE WHEN marked THEN 'UNKNOWN' ELSE 'NOTHING' END
                FROM (VALUES
                    ('new', 'ANSWER', 'ADMITTED', 0, false),
                    ('first', 'ANSWER', 'EXECUTING', 1, false),
                    ('started', 'ANSWER', 'EXECUTING', 1, true),
                    ('waiting', 'ANSWER', 'ADMITTED', 2, false),
                    ('claimed', 'ANSWER', 'EXECUTING', 3, false),
                    ('failure', 'FAILURE', 'ADMITTED', 2, false)
                ) AS old(lane, reply_kind, state, epoch, marked);
                """);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT conname FROM pg_constraint
                WHERE conrelid = 'public.agent_action'::regclass AND convalidated
                  AND conname IN ('ck_agent_action_slack_retry', 'ck_agent_action_wanted')
                """))
                .containsExactlyInAnyOrder("ck_agent_action_slack_retry", "ck_agent_action_wanted");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT lane_key || ' ' || state || ' ' || coalesce(slack_retry_block, 'open') || ' ' || seen
                FROM agent_action WHERE workspace_id = 983101 ORDER BY lane_key
                """))
                .containsExactly(
                        "claimed EXECUTING INELIGIBLE UNKNOWN",
                        "failure ADMITTED INELIGIBLE NOTHING",
                        "first EXECUTING INELIGIBLE NOTHING",
                        "new ADMITTED open NOTHING",
                        "started EXECUTING INELIGIBLE UNKNOWN",
                        "waiting ADMITTED INELIGIBLE UNKNOWN");
    }
}
