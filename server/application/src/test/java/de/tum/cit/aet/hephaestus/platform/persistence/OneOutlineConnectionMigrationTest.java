package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.assertj.core.api.ThrowingConsumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.diagnostics.FailureAnalysis;

@Tag("database")
class OneOutlineConnectionMigrationTest {
    private static final String CHANGELOG = "-one-outline-connection.xml";
    private static final String INDEX = "uq_connection_one_outline_per_workspace";
    private static final String OUTLINE_ROWS =
            "SELECT id || ' ' || state FROM connection WHERE kind = 'OUTLINE' ORDER BY id";

    @Test
    void shouldStopWhileAWorkspaceHoldsTwoThenAllowOneForEachWorkspace() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "one_outline_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        workspace(database, 979401, "two-live");
        workspace(database, 979402, "one-live");
        outline(database, 979411, 979401, "team-a", "ACTIVE");
        outline(database, 979412, 979401, "team-b", "SUSPENDED");
        outline(database, 979413, 979402, "team-c", "ACTIVE");
        outline(database, 979414, 979402, "team-d", "UNINSTALLED");

        assertThatThrownBy(() -> migrate(database))
                .satisfies(failure -> assertThat(new LiquibaseRefusalFailureAnalyzer().analyze(failure))
                        .as("the startup report tells the operator what to do")
                        .extracting(FailureAnalysis::getDescription)
                        .asString()
                        .contains("A workspace holds more than one Outline connection."));
        assertThat(PracticeMigrationFixture.column(database, OUTLINE_ROWS))
                .as("the migration chooses no connection")
                .containsExactly("979411 ACTIVE", "979412 SUSPENDED", "979413 ACTIVE", "979414 UNINSTALLED");

        PracticeMigrationFixture.execute(database, "UPDATE connection SET state = 'UNINSTALLED' WHERE id = 979412");
        migrate(database);

        assertThatThrownBy(() -> outline(database, 979415, 979401, "team-e", "PENDING"))
                .hasMessageContaining(INDEX);
        PracticeMigrationFixture.execute(database, "UPDATE connection SET state = 'SUSPENDED' WHERE id = 979411");
        assertThatThrownBy(() -> outline(database, 979415, 979401, "team-e", "ACTIVE"))
                .as("a suspended connection still holds its workspace")
                .hasMessageContaining(INDEX);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE connection SET state = 'ACTIVE' WHERE id = 979412"))
                .hasMessageContaining(INDEX);
        PracticeMigrationFixture.execute(database, "UPDATE connection SET state = 'UNINSTALLED' WHERE id = 979411");
        assertThatCode(() -> outline(database, 979415, 979401, "team-e", "ACTIVE"))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldAllowASecondConnectionAgainAfterARollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "one_outline_rollback_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        workspace(database, 979403, "rolled-back");
        outline(database, 979421, 979403, "team-a", "ACTIVE");
        migrate(database);

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));

        assertThatCode(() -> outline(database, 979422, 979403, "team-b", "ACTIVE"))
                .doesNotThrowAnyException();
        PracticeMigrationFixture.execute(database, "DELETE FROM connection WHERE id = 979422");
        migrate(database);
        assertThatThrownBy(() -> outline(database, 979422, 979403, "team-b", "ACTIVE"))
                .hasMessageContaining(INDEX);
    }

    private static void migrate(TestDatabase database) throws Exception {
        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
    }

    private static void liquibase(TestDatabase database, ThrowingConsumer<Liquibase> action) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            action.accept(liquibase);
        }
    }

    private static void workspace(TestDatabase database, long id, String slug) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(%1$d,'%2$s','W%1$d','w%1$d','ORG','ACTIVE')
                """.formatted(id, slug));
    }

    private static void outline(TestDatabase database, long id, long workspaceId, String team, String state) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO connection(id,workspace_id,kind,instance_key,state,config,outline_origin)
                VALUES(%d,%d,'OUTLINE','%s','%s',
                    '{"type":"OUTLINE","serverUrl":"https://wiki.example.test"}','https://wiki.example.test')
                """.formatted(id, workspaceId, team, state));
    }
}
