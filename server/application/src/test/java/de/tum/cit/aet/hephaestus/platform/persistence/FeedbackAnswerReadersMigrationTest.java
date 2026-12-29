package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Each answer to feedback of the last release stays closed to admins, and an approval for the narrower MCP read ends. */
@Tag("database")
class FeedbackAnswerReadersMigrationTest {
    private static final String CHANGELOG = "-feat-admins-see-feedback-answers.xml";
    private static final String ANSWERS =
            "SELECT id || ' ' || (to_jsonb(r) - 'admins_may_read')::text FROM feedback_response r ORDER BY id";

    @Test
    void shouldKeepEachAnswerClosedAndEndTheGrantsThatReadPracticesAlsoAfterARollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, seed("seed"));
        var earlier = PracticeMigrationFixture.column(database, ANSWERS);
        assertThat(earlier).isNotEmpty();

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var fingerprints =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var before = SchemaFingerprint.of(fingerprints);

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            PracticeMigrationFixture.execute(database, seed("expect"));
            // A server of the last release does not name the column.
            PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback_response(id, workspace_id, feedback_id, usefulness, created_at)
                SELECT gen_random_uuid(), workspace_id, feedback_id, 'HELPFUL', now() FROM feedback_response LIMIT 1
                """);
            assertThat(readableByAdmins(database)).isEqualTo(List.of("0 of " + (earlier.size() + 1)));
            var answers = PracticeMigrationFixture.column(database, ANSWERS);
            assertThat(answers).containsAll(earlier);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(SchemaFingerprint.difference(before, SchemaFingerprint.of(fingerprints)))
                    .isEmpty();
            assertThat(PracticeMigrationFixture.column(database, ANSWERS)).isEqualTo(answers);
            PracticeMigrationFixture.execute(database, seed("expect"));

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(readableByAdmins(database)).isEqualTo(List.of("0 of " + answers.size()));
            PracticeMigrationFixture.execute(database, seed("expect"));
        }
    }

    @Test
    void shouldAcceptTheSeedOnASchemaThatHasTheChange() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");

        PracticeMigrationFixture.execute(database, seed("seed"));

        PracticeMigrationFixture.execute(database, seed("expect"));
    }

    private static List<?> readableByAdmins(TestDatabase database) {
        return PracticeMigrationFixture.column(
                database,
                "SELECT count(*) FILTER (WHERE admins_may_read) || ' of ' || count(*) FROM feedback_response");
    }

    private static String seed(String part) throws Exception {
        try (var input = Objects.requireNonNull(FeedbackAnswerReadersMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/mcp-grants-read-steps." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
