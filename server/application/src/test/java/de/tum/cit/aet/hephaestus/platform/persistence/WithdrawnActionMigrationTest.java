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

/** An action of the last release stays as it is, and one that runs during the upgrade can be withdrawn after it. */
@Tag("database")
class WithdrawnActionMigrationTest {
    private static final String CHANGELOG = "-feat-stop-what-has-not-started.xml";
    private static final String ROWS =
            "SELECT idempotency_key || ' ' || state || ' ' || wanted FROM agent_action ORDER BY idempotency_key";

    @Test
    void shouldKeepTheActionsAndLetARunningOneBeWithdrawn() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "withdrawn_action_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (983104, 'withdrawn-983104', 'Withdrawn', 'withdrawn-983104', 'ORG', 'ACTIVE')""");
        action(database, "removal", "GONE");
        action(database, "running", "PRESENT");
        action(database, "waiting", "PRESENT");
        PracticeMigrationFixture.execute(database, """
                UPDATE agent_action SET state = 'EXECUTING', attempts = 1, lease_epoch = 1,
                    leased_until = now() + interval '1 hour' WHERE idempotency_key = 'running'""");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, ROWS))
                .containsExactly("removal ADMITTED GONE", "running EXECUTING PRESENT", "waiting ADMITTED PRESENT");
        withdraw(database, "running");
        assertThatThrownBy(() -> withdraw(database, "waiting"))
                .rootCause()
                .hasMessageContaining("an action identity is immutable");
        assertThat(PracticeMigrationFixture.column(database, ROWS))
                .containsExactly("removal ADMITTED GONE", "running EXECUTING NOT_SENT", "waiting ADMITTED PRESENT");
    }

    private static void withdraw(TestDatabase database, String key) {
        PracticeMigrationFixture.execute(
                database, "UPDATE agent_action SET wanted = 'NOT_SENT' WHERE idempotency_key = '" + key + "'");
    }

    private static void action(TestDatabase database, String key, String wanted) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, state, attempts, lease_epoch, wanted, seen)
                VALUES (gen_random_uuid(), 983104, 'SLACK_POST', '%1$s', '%1$s', 'v1:%1$s', '{}', 3, now(), now(),
                    now(), 'ADMITTED', 0, 0, '%2$s', 'NOTHING')""".formatted(key, wanted));
    }
}
