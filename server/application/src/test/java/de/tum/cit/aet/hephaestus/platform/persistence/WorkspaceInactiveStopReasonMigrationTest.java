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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Two upgrades of a workspace, in their order on one database. The previous release reads each stop reason by its name,
 * so a rollback leaves none that it does not know. Work that was requested before the upgrade and before a narrowing
 * stays refused after it: nobody recorded whose authority narrowed then.
 */
@Tag("database")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WorkspaceInactiveStopReasonMigrationTest {
    private static final String CHANGELOG = "-feat-workspace-inactive-stop-reason.xml";
    private static final String OWN_WORK = "-fix-leave-ends-only-own-work.xml";

    private static TestDatabase owner;

    @BeforeAll
    static void createDatabase() {
        String databaseName = "workspace_inactive_stop_reason";
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        owner = PostgreSQLTestContainer.asOwner(database);
    }

    @Test
    @Order(1)
    void shouldGiveAWithheldActionAReasonThatThePreviousReleaseReadsWhenTheMigrationIsRolledBack() throws Exception {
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

    @Test
    @Order(2)
    void shouldCountEveryNarrowingBeforeTheUpgradeForEverybody() throws Exception {
        PracticeMigrationFixture.upgradeBefore(owner, "prod", OWN_WORK);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status, authority_generation)
                VALUES (979601, 'narrowed-course', 'Narrowed course', 'narrowed-course', 'ORG', 'ACTIVE', 4),
                       (979602, 'quiet-course', 'Quiet course', 'quiet-course', 'ORG', 'ACTIVE', 0);
                INSERT INTO account(id, display_name) VALUES (979611, 'Member');
                INSERT INTO membership(workspace_id, account_id, role) VALUES (979601, 979611, 'MEMBER');
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", OWN_WORK);
        }

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT closed_generation::text FROM workspace WHERE id IN (979601, 979602) ORDER BY id"))
                .containsExactly("4", "0");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT narrowed_generation::text FROM membership WHERE account_id = 979611"))
                .containsExactly("0");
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
