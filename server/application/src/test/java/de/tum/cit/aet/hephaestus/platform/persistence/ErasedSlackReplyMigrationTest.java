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

/** An erasure asks again on the action of the reply, so its old deletes go, and each action of a reply stays. */
@Tag("database")
class ErasedSlackReplyMigrationTest {
    private static final String CHANGELOG = "-feat-an-erased-slack-reply-on-its-row.xml";

    @Test
    void shouldDropTheOldDeletesAndKeepTheActionsOfTheReplies() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "erased_slack_reply_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (983103, 'erased-983103', 'Erased', 'erased-983103', 'ORG', 'ACTIVE')""");
        action(database, "SLACK_REPLY_DELETE", "erasure-reply:one", "GONE");
        action(database, "SLACK_POST", "slack_reply:one", "PRESENT");
        action(database, "SLACK_POST", "slack_reply:two", "GONE");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT idempotency_key FROM agent_action ORDER BY idempotency_key"))
                .containsExactly("slack_reply:one", "slack_reply:two");
        assertThatThrownBy(() -> action(database, "SLACK_REPLY_DELETE", "erasure-reply:two", "GONE"))
                .rootCause()
                .hasMessageContaining("ck_agent_action_kind");
    }

    private static void action(TestDatabase database, String kind, String key, String wanted) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, attempts, lease_epoch, wanted, seen)
                VALUES (gen_random_uuid(), 983103, '%1$s', '%2$s', '%2$s', 'v1:%2$s', '{}', 3, now(), now(), now(),
                    'ADMITTED', 0, 0, '%3$s', 'NOTHING')""".formatted(kind, key, wanted));
    }
}
