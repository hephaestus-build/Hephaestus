package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The stopped upgrade that names a workspace's end date its default project end: a stored date stays under the new
 * column name, and the rollback brings back the previous name with the same date.
 */
@Tag("database")
class DefaultProjectEndMigrationTest {

    private static final String CHANGELOG = "-refactor-default-project-end.xml";
    private static final long WORKSPACE = 979301;
    private static final String ENDS_ON = "2027-02-28";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepTheStoredDateUnderTheNewNameAndBackUnderThePreviousName(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("default_project_end_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(%1$d,'w%1$d','W%1$d','w%1$d','ORG','ACTIVE');
                INSERT INTO team_work_retention(workspace_id,course_ends_on,updated_at)
                VALUES(%1$d,DATE '%2$s',now());
                """.formatted(WORKSPACE, ENDS_ON));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT default_project_ends_on::text FROM team_work_retention WHERE workspace_id="
                                    + WORKSPACE))
                    .as("the stored date stays under the new name")
                    .containsExactly(ENDS_ON);
            assertThat(columns(database)).containsExactly("default_project_ends_on", "updated_at", "workspace_id");

            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT course_ends_on::text FROM team_work_retention WHERE workspace_id=" + WORKSPACE))
                    .as("the rollback brings back the previous name with the same date")
                    .containsExactly(ENDS_ON);
            assertThat(columns(database)).containsExactly("course_ends_on", "updated_at", "workspace_id");
        }
    }

    private static List<@Nullable String> columns(TestDatabase database) {
        return PracticeMigrationFixture.column(database, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='team_work_retention'
                ORDER BY column_name
                """);
    }
}
