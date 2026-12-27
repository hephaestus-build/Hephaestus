package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class SourceFactsMigrationTest {
    private static final String CHANGELOG = "-refactor-source-names-its-practice-and-review.xml";
    private static final String TEAM = "{00000000-0000-0000-0000-000000985390}";
    private static final String WRONG = """
        SELECT b.id FROM text_source b
        LEFT JOIN result s ON s.id = b.result_id LEFT JOIN review r ON r.id = s.review_id
        WHERE (b.practice_id, b.review_id, b.review_audience) IS DISTINCT FROM (s.practice_id, s.review_id, r.audience)
        """;

    /** Feedback 6 rests on an operational result, 7 on a personal one and 8 on a team's, each of its own review. */
    private static final String ONE_OF_EACH_AUDIENCE = """
        SET session_replication_role = replica;
        INSERT INTO review
        SELECT added.* FROM review seeded, jsonb_populate_record(seeded, jsonb_build_object(
            'id', '00000000-0000-0000-0000-000000985314', 'item_id', 985304, 'audience', 'OPERATIONAL')) added
        WHERE seeded.id = '00000000-0000-0000-0000-000000985311';
        INSERT INTO result
        SELECT added.* FROM result seeded, (VALUES (1), (4)) review (n), jsonb_populate_record(seeded,
            jsonb_build_object('id', '00000000-0000-0000-0000-00000098532' || n,
                'review_id', '00000000-0000-0000-0000-00000098531' || n, 'item_id', 985300 + n)) added
        WHERE seeded.id = '00000000-0000-0000-0000-000000985322';
        INSERT INTO feedback
        SELECT added.* FROM (VALUES (6, 1, 4), (7, 1, 1), (8, 2, 2)) own (n, like_n, review)
        JOIN feedback seeded ON seeded.id = CAST('00000000-0000-0000-0000-00000098533' || like_n AS uuid),
            jsonb_populate_record(seeded, jsonb_build_object('id', '00000000-0000-0000-0000-00000098533' || n,
                'review_id', '00000000-0000-0000-0000-00000098531' || review,
                'reviewed_item_id', 985300 + review)) added;
        INSERT INTO text_source (id, workspace_id, feedback_id, result_id, person_account_id, ordinal)
        SELECT gen_random_uuid(), 985300, CAST('00000000-0000-0000-0000-00000098533' || n AS uuid),
               CAST('00000000-0000-0000-0000-00000098532' || result AS uuid), 985300, 0
        FROM (VALUES (6, 4), (7, 1), (8, 2)) own (n, result);
        RESET session_replication_role;
        """;

    /** The filter by practice of the staff list, as it was before the change set. */
    private static final String OF_THE_PRACTICE = TeamAudience.FEEDBACK_READABLE
            + " AND EXISTS (SELECT 1 FROM text_source b JOIN result r ON r.id = b.result_id"
            + " AND r.workspace_id = b.workspace_id WHERE b.feedback_id = f.id AND r.practice_id = 985300 AND "
            + TeamAudience.STAFF_RESULT + ")";

    @Test
    void shouldCopyThePracticeAndTheReviewOfEachResult() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        execute(administrator(database), seed());
        execute(administrator(database), ONE_OF_EACH_AUDIENCE);
        assertThat(column(database, "SELECT id FROM text_source WHERE feedback_id IS NOT NULL"))
                .hasSizeGreaterThan(2);
        var beforeInTheTeam = readable(database, TeamAudience.FEEDBACK_READABLE, TEAM);
        assertThat(readable(database, TeamAudience.FEEDBACK_READABLE, "{}")).isEqualTo(ids(1, 6, 7));
        assertThat(beforeInTheTeam).isEqualTo(ids(1, 2, 4, 6, 7, 8));
        assertThat(readable(database, OF_THE_PRACTICE, "{}")).isEqualTo(ids(6));
        assertThat(readable(database, OF_THE_PRACTICE, TEAM)).isEqualTo(ids(4, 6, 8));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(column(database, WRONG)).isEmpty();
            // The same rows as before, except feedback 4. Its review limits no reader, but it rests on a team's result,
            // so the earlier upgrade made it private.
            assertThat(staffList(database, "{}", "{}")).isEqualTo(ids(1, 6, 7));
            assertThat(staffList(database, TEAM, "{}")).isEqualTo(ids(1, 2, 6, 7, 8));
            assertThat(staffList(database, "{}", "{\"practiceIds\":[985300]}")).isEqualTo(ids(6));
            assertThat(staffList(database, TEAM, "{\"practiceIds\":[985300]}")).isEqualTo(ids(6, 8));
            Map.of(
                            "review_audience = 'LATER'", "check constraint \"ck_text_source_review_audience\"",
                            "review_audience = NULL", "check constraint \"ck_text_source_result_facts\"",
                            "practice_id = NULL", "check constraint \"ck_text_source_result_facts\"",
                            "review_id = NULL", "check constraint \"ck_text_source_result_facts\"")
                    .forEach((change, refusal) -> assertThatThrownBy(() -> execute(
                                    database, "UPDATE text_source SET " + change + " WHERE feedback_id IS NOT NULL"))
                            .as(change)
                            .hasStackTraceContaining(refusal));
            // A writer that does not know the columns, as the previous release.
            writeAgain(database);
            assertThat(column(database, WRONG)).isEmpty();
            assertThatThrownBy(() -> execute(database, """
                    UPDATE text_source SET feedback_id = '00000000-0000-0000-0000-000000985331'
                    WHERE id = '00000000-0000-0000-0000-000000985340'
                    """))
                    .as("a source moves to feedback that others may read")
                    .hasStackTraceContaining("feedback rests only on results that its readers may read");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            writeAgain(database);
            assertThat(readable(database, TeamAudience.FEEDBACK_READABLE, TEAM)).isEqualTo(beforeInTheTeam);
            assertThatThrownBy(() -> execute(database, """
                    UPDATE text_source SET result_id = '00000000-0000-0000-0000-000000985322', workspace_id = 985300,
                           feedback_id = '00000000-0000-0000-0000-000000985331'
                    WHERE id = '00000000-0000-0000-0000-000000985340'
                    """))
                    .hasStackTraceContaining("feedback rests only on results that its readers may read");
        }
    }

    private static List<@Nullable String> readable(TestDatabase database, String condition, String teams) {
        return column(
                database,
                "SELECT f.id FROM feedback f WHERE f.workspace_id = 985300 AND "
                        + condition.replace(":readableTeams", "'" + teams + "'").replace(":endedReviews", "'{}'")
                        + " ORDER BY f.id");
    }

    /** The rows of the query that the staff list runs. */
    private static List<@Nullable String> staffList(TestDatabase database, String teams, String filter) {
        return column(
                database,
                FeedbackQueryRepository.FILTERED
                                .replace(":workspaceId", "985300")
                                .replace(":filter", "'" + filter + "'")
                                .replace(":readableTeams", "'" + teams + "'")
                                .replace(":endedReviews", "'{}'")
                        + " SELECT id FROM filtered ORDER BY id");
    }

    private static List<String> ids(int... feedback) {
        return IntStream.of(feedback)
                .mapToObj(n -> "00000000-0000-0000-0000-00000098533" + n)
                .toList();
    }

    /** Replaces the source of the team's feedback, which rests on a result of its own review. */
    private static void writeAgain(TestDatabase database) {
        execute(database, """
            DELETE FROM text_source WHERE id = '00000000-0000-0000-0000-000000985340';
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES ('00000000-0000-0000-0000-000000985340',985300,'00000000-0000-0000-0000-000000985332',
                    '00000000-0000-0000-0000-000000985322',985300,0)
            """);
    }

    /** The seed turns the triggers off, which only a superuser may do. */
    private static TestDatabase administrator(TestDatabase database) {
        var administrator = PostgreSQLTestContainer.administrator();
        return new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password());
    }

    private static String seed() throws Exception {
        try (var input = Objects.requireNonNull(
                SourceFactsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/feedback-audience.seed.sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
