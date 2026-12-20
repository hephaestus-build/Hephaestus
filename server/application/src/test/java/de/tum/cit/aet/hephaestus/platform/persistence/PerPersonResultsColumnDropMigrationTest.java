package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #5365: the release after the one that stopped reading per-person results drops their column. The configuration
 * audit rows that recorded the removal stay.
 */
@Tag("database")
class PerPersonResultsColumnDropMigrationTest {
    private static final String REMOVAL = "-feat-private-data-operator-model.xml";
    private static final String DROP = "-chore-drop-per-person-results-column.xml";
    private static final long WORKSPACE = 979_420;

    @Test
    void shouldDropTheColumnAndKeepTheRecordedRemovalWhenTheReleaseAfterTheRemovalUpgrades() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "per_person_drop_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", REMOVAL);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status,per_person_results_for_admins)
                VALUES(%1$d,'w%1$d','W%1$d','w%1$d','ORG','ACTIVE',true);
                """.formatted(WORKSPACE));
        PracticeMigrationFixture.upgradeBefore(database, "prod", DROP);
        assertThat(audit(database)).hasSize(1);
        assertThat(columns(database)).containsExactly("per_person_results_for_admins");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", DROP);

            assertThat(columns(database)).isEmpty();
            assertThat(audit(database))
                    .containsExactly("SYSTEM WORKSPACE_VISIBILITY DELETED {\"perPersonResultsForAdmins\":true} null");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", DROP);

            // Neither the previous release nor the one before it reads the setting, so it comes back off.
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT per_person_results_for_admins::text FROM workspace WHERE id = " + WORKSPACE))
                    .containsExactly("false");
            assertThat(audit(database)).hasSize(1);
        }
    }

    private static List<@Nullable String> columns(TestDatabase database) {
        return PracticeMigrationFixture.column(
                database,
                "SELECT column_name::text FROM information_schema.columns WHERE table_schema = 'public'"
                        + " AND table_name = 'workspace' AND column_name = 'per_person_results_for_admins'");
    }

    private static List<String> audit(TestDatabase database) {
        return PracticeMigrationFixture.column(
                        database,
                        "SELECT actor_kind || ' ' || entity_type || ' ' || action || ' '"
                                + " || COALESCE(old_value, 'null') || ' ' || COALESCE(new_value, 'null')"
                                + " FROM config_audit_event WHERE workspace_id = " + WORKSPACE
                                + " AND entity_type = 'WORKSPACE_VISIBILITY'")
                .stream()
                .map(String::valueOf)
                .toList();
    }
}
