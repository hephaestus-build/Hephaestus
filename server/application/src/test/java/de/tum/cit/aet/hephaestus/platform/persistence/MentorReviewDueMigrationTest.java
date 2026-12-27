package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("database")
class MentorReviewDueMigrationTest {
    @ParameterizedTest
    @CsvSource({
        "-fix-paused-workspace-review-requests.xml, mentor_review_due, mentor_review_oldest_waiting",
        "-fix-paused-work-places-and-teams.xml, mentor_review_work_places_due, mentor_review_teams"
    })
    void shouldRestoreBothReviewFunctionsAndTheirGrantsOnRollback(String changelog, String first, String second)
            throws Exception {
        String functions = """
                SELECT concat_ws(' ', pg_get_functiondef(oid), proowner, proacl)
                FROM pg_proc WHERE pronamespace = 'public'::regnamespace
                    AND proname IN ('%s', '%s')
                ORDER BY proname
                """.formatted(first, second);
        var database = PracticeMigrationFixture.historyBefore("prod", changelog);
        var before = PracticeMigrationFixture.column(database, functions);
        assertThat(before).hasSize(2);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
            assertThat(PracticeMigrationFixture.column(database, functions)).doesNotContainAnyElementsOf(before);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", changelog);
            assertThat(PracticeMigrationFixture.column(database, functions)).isEqualTo(before);
        }
    }
}
