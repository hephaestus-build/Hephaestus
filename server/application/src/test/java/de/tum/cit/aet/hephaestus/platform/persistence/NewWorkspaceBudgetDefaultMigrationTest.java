package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The instance gets a default for the shared-model budget of a new workspace. The upgrade sets no default, so a new
 * workspace starts without a choice until an instance admin sets one.
 */
@Tag("database")
class NewWorkspaceBudgetDefaultMigrationTest {
    private static final String CHANGELOG = "-cycle-a-budget-default.xml";
    private static final String CHANGE_SETS = "'1797836373227-1', '1797836373227-2'";
    private static final String DEFAULT = "SELECT coalesce(new_workspace_monthly_llm_budget_usd::text, '-') || '/'"
            + " || new_workspace_llm_budget_unlimited FROM instance_llm_settings WHERE id = 1";

    /** A second run of each change set, as after a run that stopped before Liquibase recorded it, changes nothing. */
    @Test
    void shouldAddNoDefaultAndRunAgainWithoutAChange() throws Exception {
        var owner = database("budget_default_upgrade_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        assertThat(PracticeMigrationFixture.column(owner, DEFAULT)).containsExactly("-/false");

        PracticeMigrationFixture.execute(
                owner, "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = 40.00 WHERE id = 1");
        PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id IN (" + CHANGE_SETS + ")");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(owner, DEFAULT)).containsExactly("40.00/false");
    }

    /** The database refuses a negative default. A default of zero pauses the paid calls of a new workspace. */
    @Test
    void shouldRefuseANegativeDefault() throws Exception {
        var owner = database("budget_default_check_");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = -1.00 WHERE id = 1"))
                .hasStackTraceContaining("ck_instance_llm_settings_new_workspace_budget");
        PracticeMigrationFixture.execute(
                owner, "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = 0.00 WHERE id = 1");
        assertThat(PracticeMigrationFixture.column(owner, DEFAULT)).containsExactly("0.00/false");
    }

    /** A rollback removes the default; the previous release never read it. */
    @Test
    void shouldRemoveTheDefaultOnRollback() throws Exception {
        var owner = database("budget_default_rollback_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT count(*) FROM information_schema.columns WHERE table_name = 'instance_llm_settings'"
                                + " AND column_name LIKE 'new_workspace_%'"))
                .containsExactly("0");
        assertThat(PracticeMigrationFixture.column(owner, "SELECT count(*) FROM instance_llm_settings"))
                .containsExactly("1");
    }

    private static TestDatabase database(String prefix) {
        String name = prefix + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }
}
