package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackAudience;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class FeedbackAudienceMigrationTest {
    private static final String CHANGELOG = "-refactor-feedback-names-its-audience.xml";

    @Test
    void shouldCopyTheAudienceAndTheItemOfEachReview() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        execute(administrator(database), seed("seed"));
        var shownBefore = shown(database, TeamAudience.FEEDBACK);
        assertThat(shownBefore)
                .contains("00000000-0000-0000-0000-000000985331")
                .doesNotContain(
                        "00000000-0000-0000-0000-000000985332",
                        "00000000-0000-0000-0000-000000985333",
                        "00000000-0000-0000-0000-000000985334",
                        "00000000-0000-0000-0000-000000985335");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            execute(database, seed("expect"));
            assertThat(shown(database, FeedbackAudience.SHOWN))
                    .as("each row has the readers that it had")
                    .isEqualTo(shownBefore);
            // A writer that does not know the columns, as the previous release.
            write(database, "After the upgrade");
            assertThat(column(database, """
                    SELECT concat_ws('|', audience, audience_team_id, reviewed_item_id)
                      FROM feedback WHERE body = 'After the upgrade'
                    """)).containsExactly("OPEN|4");
            Map.of(
                            "NULL", "null value in column \"audience\"",
                            "'LATER'", "check constraint \"ck_feedback_audience\"",
                            "'TEAM'", "check constraint \"ck_feedback_audience_team\"")
                    .forEach((audience, refusal) -> assertThatThrownBy(() -> execute(
                                    database,
                                    "UPDATE feedback SET audience = " + audience + " WHERE body = 'After the upgrade'"))
                            .as("audience %s without a team", audience)
                            .hasStackTraceContaining(refusal));

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            write(database, "After the rollback");
            assertThat(shown(database, TeamAudience.FEEDBACK)).containsAll(shownBefore);
            // The earlier rule compares only the teams, so it takes the result of the private review.
            execute(database, source(3));
        }
    }

    @Test
    void shouldTakeTheSeedOnAReleaseThatHasTheAudience() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");

        execute(administrator(database), seed("seed"));

        execute(database, seed("expect"));
    }

    @Test
    void shouldRefuseAnAudienceOrAVersionKindThatNoCaseNames() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        execute(administrator(database), seed("seed"));
        // Review 5 has a version kind and review 6 an audience that a later release could add. Each has a result.
        execute(administrator(database), """
            ALTER TABLE review DROP CONSTRAINT ck_review_audience, DROP CONSTRAINT ck_review_version_kind;
            SET session_replication_role = replica;
            INSERT INTO review
            SELECT later.* FROM review open,
                (VALUES (5, 'PERSONAL', 'LATER'), (6, 'LATER', 'ITEM_REVISION')) added (n, audience, version_kind),
                jsonb_populate_record(open, jsonb_build_object(
                    'id', '00000000-0000-0000-0000-00000098531' || n,
                    'audience', added.audience, 'version_kind', added.version_kind)) later
            WHERE open.id = '00000000-0000-0000-0000-000000985311';
            INSERT INTO result
            SELECT later.* FROM result seeded, generate_series(5, 6) n,
                jsonb_populate_record(seeded, jsonb_build_object(
                    'id', '00000000-0000-0000-0000-00000098532' || n,
                    'review_id', '00000000-0000-0000-0000-00000098531' || n,
                    'practice_id', 985300 + n, 'item_id', 985301)) later
            WHERE seeded.id = '00000000-0000-0000-0000-000000985322';
            RESET session_replication_role;
            """);

        for (int review : List.of(5, 6)) {
            assertThatThrownBy(() -> execute(database, """
                    INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
                    VALUES (gen_random_uuid(),985300,'00000000-0000-0000-0000-00000098531%d',985300,'PRACTICE_PAGE','READY','Later')
                    """.formatted(review)))
                    .as("feedback of review %d", review)
                    .hasStackTraceContaining("null value in column \"audience\"");
            assertThatThrownBy(() -> execute(database, source(review)))
                    .as("open feedback on a result of review %d", review)
                    .hasStackTraceContaining("feedback rests only on results that its readers may read");
        }
    }

    private static List<@Nullable String> shown(TestDatabase database, String condition) {
        return column(database, "SELECT f.id FROM feedback f WHERE " + condition + " ORDER BY f.id");
    }

    /** The seeded open feedback also rests on the seeded result {@code result}. */
    private static String source(int result) {
        return """
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES (gen_random_uuid(),985300,'00000000-0000-0000-0000-000000985331',
                    '00000000-0000-0000-0000-00000098532%d',985300,0)
            """.formatted(result);
    }

    private static void write(TestDatabase database, String body) {
        execute(database, """
            INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
            SELECT gen_random_uuid(),workspace_id,review_id,person_account_id,'PRACTICE_PAGE','READY','%s'
            FROM feedback WHERE id='00000000-0000-0000-0000-000000992314'
            """.formatted(body));
    }

    /** The seed turns the triggers off, which only a superuser may do. */
    private static TestDatabase administrator(TestDatabase database) {
        var administrator = PostgreSQLTestContainer.administrator();
        return new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password());
    }

    private static String seed(String step) throws Exception {
        try (var input = Objects.requireNonNull(FeedbackAudienceMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/feedback-audience." + step + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
