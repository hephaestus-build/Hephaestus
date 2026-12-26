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
class MentorReviewDueMigrationTest {
    private static final String CHANGELOG = "-fix-paused-workspace-review-requests.xml";
    private static final String FUNCTIONS = """
            SELECT concat_ws(' ', pg_get_functiondef(oid), proowner, proacl)
            FROM pg_proc WHERE pronamespace = 'public'::regnamespace
                AND proname IN ('mentor_review_due', 'mentor_review_oldest_waiting')
            ORDER BY proname
            """;

    @Test
    void shouldRestoreBothReviewFunctionsAndTheirGrantsOnRollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        var before = PracticeMigrationFixture.column(database, FUNCTIONS);
        assertThat(before).hasSize(2);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, FUNCTIONS)).doesNotContainAnyElementsOf(before);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, FUNCTIONS)).isEqualTo(before);
        }
    }
}
