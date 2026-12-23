package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The previous release reads each stop reason by its name, so a rollback leaves none that it does not know. */
@Tag("database")
class WorkspaceInactiveStopReasonMigrationTest {
    private static final String CHANGELOG = "-feat-workspace-inactive-stop-reason.xml";

    @Test
    void shouldGiveAWithheldActionAReasonThatThePreviousReleaseReadsWhenTheMigrationIsRolledBack() throws Exception {
        String databaseName = "workspace_inactive_stop_reason";
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            end(owner, "a-withheld", "WORKSPACE_INACTIVE");
            end(owner, "b-silenced", "SILENCED");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(reasons(owner)).containsExactly("WITHDRAWN", "SILENCED");
        assertThatThrownBy(() -> end(owner, "c-late", "WORKSPACE_INACTIVE"))
                .hasStackTraceContaining("ck_agent_action_stop_reason");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE agent_action SET stop_reason = 'EXPIRED' WHERE lane_key = 'b-silenced'"))
                .as("the guard of the outbox works again")
                .hasStackTraceContaining("an ended action is immutable");
    }

    private static void end(TestDatabase owner, String key, String reason) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, max_attempts,
                    stop_reason, ended_at, created_at, updated_at, next_attempt_at)
                VALUES (gen_random_uuid(), 'EMAIL', '%1$s', '%1$s', '%1$s', 'CANCELLED', 3,
                    '%2$s', now(), now(), now(), now())
                """.formatted(key, reason));
    }

    private static List<@Nullable String> reasons(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, "SELECT stop_reason FROM agent_action ORDER BY lane_key");
    }
}
