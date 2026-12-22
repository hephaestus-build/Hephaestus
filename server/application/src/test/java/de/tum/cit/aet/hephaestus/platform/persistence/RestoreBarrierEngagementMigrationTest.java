package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class RestoreBarrierEngagementMigrationTest {
    private static final String CHANGELOG = "-feat-restore-barrier-engagement.xml";

    @Test
    void shouldLeaveAnExistingHoldUnattributedAndKeepItActiveOnRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("restore_barrier_engagement");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(
                database, "INSERT INTO restore_barrier (id, held_since) VALUES (1, '2026-01-02T00:00:00Z')");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT raised_for_restore_point IS NULL FROM restore_barrier WHERE id = 1"))
                    .containsExactly("t");
            PracticeMigrationFixture.execute(
                    database,
                    "UPDATE restore_barrier SET raised_for_restore_point = '2026-01-01T00:00:00Z' WHERE id = 1");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT held_since = '2026-01-02T00:00:00Z' AND lifted_at IS NULL
                    FROM restore_barrier WHERE id = 1
                    """)).containsExactly("t");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'restore_barrier'
                      AND column_name = 'raised_for_restore_point'
                    """)).isEmpty();
        }
    }
}
