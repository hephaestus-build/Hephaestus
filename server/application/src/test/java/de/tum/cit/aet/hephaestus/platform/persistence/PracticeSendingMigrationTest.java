package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class PracticeSendingMigrationTest {
    private static final String CHANGELOG = "-feat-practice-pages.xml";

    @Test
    void shouldPreserveGroupDeliveryRulesAndKeepUndecidedPracticesOffOnRollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO practice_group(id, workspace_id, slug, name, feedback_mode, work_copy_enabled)
                VALUES (992990, 992101, 'delivery-migration', 'Delivery migration', 'AUTOMATIC', false);
                UPDATE practice SET group_id = 992990, feedback_mode = NULL, work_copy_enabled = true WHERE id = 992121;
                """);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT feedback_mode || '/' || work_copy_enabled || '/' || sending_decided
                    FROM practice WHERE id = 992121
                    """)).containsExactly("AUTOMATIC/false/true");

            PracticeMigrationFixture.execute(database, "UPDATE practice SET sending_decided = false WHERE id = 992121");
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT feedback_mode FROM practice WHERE id = 992121"))
                    .containsExactly("OFF");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT count(*)::text FROM practice_group WHERE id = 992990 AND feedback_mode IS NULL
                    """)).containsExactly("1");
        }
    }
}
