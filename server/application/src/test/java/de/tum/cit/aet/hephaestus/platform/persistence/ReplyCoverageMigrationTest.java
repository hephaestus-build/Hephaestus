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
class ReplyCoverageMigrationTest {
    private static final String CHANGELOG = "-feat-slack-reply-coverage.xml";

    @Test
    void shouldInstallTheRequestCascadeAndRollBackAnEmptyCoverageStore() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("reply_coverage");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT pg_catalog.pg_get_constraintdef(oid) FROM pg_catalog.pg_constraint
                WHERE conrelid = 'public.reply_coverage'::regclass AND conname = 'sfk_reply_coverage_request'
                """))
                    .singleElement()
                    .asString()
                    .contains("FOREIGN KEY (account_id, request_id)", "ON DELETE CASCADE");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, "SELECT to_regclass('public.reply_coverage') IS NULL"))
                    .containsExactly("t");
        }
    }
}
