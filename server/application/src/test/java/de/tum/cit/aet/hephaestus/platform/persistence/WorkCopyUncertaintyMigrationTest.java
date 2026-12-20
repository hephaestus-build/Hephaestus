package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class WorkCopyUncertaintyMigrationTest {
    private static final String CHANGELOG = "-feat-work-copy-uncertainty-proof.xml";

    @Test
    void allowsOnlyTheFirstResolutionAndOnlyWhenNoOtherFieldChanges() throws Exception {
        String databaseName = "work_copy_uncertainty_migration";
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (991502, 'proof-workspace', 'Proof workspace', 'proof-workspace', 'ORG', 'ACTIVE');
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key,
                    state, attempts, max_attempts, write_started_at, stop_reason, ended_at, created_at, updated_at,
                    next_attempt_at)
                VALUES (gen_random_uuid(), 991502, 'DELIVER_FEEDBACK', 'work-target:991502:github:123#31',
                    'proof-action', 'work:v1:proof-action', 'UNCERTAIN', 1, 3, now(), 'WRITE_UNCONFIRMED',
                    now(), now(), now(), now());
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var statements = connection.createStatement()) {
            assertThatExceptionOfType(SQLException.class)
                    .isThrownBy(
                            () -> statements.executeUpdate(update("uncertainty_resolution = 'FOUND', attempts = 2")))
                    .satisfies(failure -> assertThat(failure.getSQLState()).isEqualTo("55000"));
            assertThat(statements.executeUpdate(update("uncertainty_resolution = 'FOUND'")))
                    .isEqualTo(1);
            for (String change : List.of(
                    "uncertainty_resolution = 'FOUND'", "uncertainty_resolution = 'ABSENT'",
                    "uncertainty_resolution = NULL", "attempts = 2")) {
                assertThatExceptionOfType(SQLException.class)
                        .isThrownBy(() -> statements.executeUpdate(update(change)))
                        .satisfies(failure -> assertThat(failure.getSQLState()).isEqualTo("55000"));
            }
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT state || ':' || stop_reason || ':' || uncertainty_resolution || ':' || attempts
                    FROM agent_action WHERE idempotency_key = 'proof-action'
                    """))
                    .containsExactly("UNCERTAIN:WRITE_UNCONFIRMED:FOUND:1");
        }
    }

    private static String update(String change) {
        return "UPDATE agent_action SET " + change + " WHERE idempotency_key = 'proof-action'";
    }
}
