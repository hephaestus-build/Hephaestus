package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeV1ConstraintDatabaseTest {
    private static final String REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String RESULT = "00000000-0000-0000-0000-000000978021";
    private static final String PROBLEM = "00000000-0000-0000-0000-000000978031";

    @Test
    void shouldAdmitResultsFromTheFrozenAssignmentAfterAllMigrations() throws Exception {
        // Result admission must use the frozen assignment even when the item or practice has changed.
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT pg_get_functiondef(tgfoid) FROM pg_trigger
                WHERE tgrelid = 'public.review_check'::regclass AND tgname = 'result_insert'
                """))
                .singleElement()
                .asString()
                .doesNotContainPattern("(?i)\\b(?:FROM|JOIN)\\s+(?:public\\.)?(?:item|practice_version)\\b");
    }

    @Test
    void shouldRejectResultsOutsideThePinnedReview() {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = NativePracticeFixture.insertResult("MET", "'{}'");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, insert.replace("workspace_id,id,978004", "978002,id,978004")))
                .hasMessageContaining("result review is outside workspace");
        assertThatThrownBy(() ->
                        PracticeMigrationFixture.execute(database, insert.replace("978004,978005", "978004,978099")))
                .hasMessageContaining("result does not match pinned practice version");
        PracticeMigrationFixture.execute(database, """
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
            VALUES('00000000-0000-0000-0000-000000978012',978001,978006,'scm.pull_request','TRIAL','native-v1',
                   'TRIAL',now(),'ITEM_REVISION','OPERATIONAL')
            """);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, insert.replace(REVIEW, "00000000-0000-0000-0000-000000978012")))
                .hasMessageContaining("a trial review has no results");

        // Match the assignment but disagree with the review. The assignment is immutable, so its guard is off here.
        PracticeMigrationFixture.execute(
                database,
                "ALTER TABLE review_item DISABLE TRIGGER USER; UPDATE review_item SET item_version='other' WHERE review_id='"
                        + REVIEW + "'; ALTER TABLE review_item ENABLE TRIGGER USER");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, insert.replace("item_version,978003", "'other',978003")))
                .hasMessageContaining("item result differs from review scope/version");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldAcceptANotMetResultOnlyWithItsProblemsAndRefuseEachChange(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        assertRefused(database, NativePracticeFixture.insertResult("NOT_MET", "NULL"), "invalid problem count");
        assertRefused(database, NativePracticeFixture.insertResult("MET", "'[]'"), "ck_check_facts_type");
        assertRefused(
                database,
                NativePracticeFixture.insertResult("COULD_NOT_DETERMINE", "NULL"),
                "ck_result_open_questions");
        var problem = NativePracticeFixture.insertProblem(PROBLEM, 0, "MINOR", "{}", "Retry");
        assertRefused(
                database,
                "BEGIN; " + NativePracticeFixture.insertResult("MET", "'{}'") + ";" + problem + "COMMIT",
                "invalid problem count");
        PracticeMigrationFixture.execute(
                database, "BEGIN; " + NativePracticeFixture.insertResult("NOT_MET", "NULL") + ";" + problem + "COMMIT");

        assertRefused(database, "DELETE FROM finding WHERE check_id='" + RESULT + "'", "invalid problem count");
        assertRefused(database, "DELETE FROM evidence WHERE check_id='" + RESULT + "'", "incomplete problem proof");
        assertRefused(database, "UPDATE review_check SET summary='Rewrite the claim' WHERE id='" + RESULT + "'", "immutable");
        PracticeMigrationFixture.execute(
                database, "UPDATE review_check SET replaced_at=recorded_at WHERE id='" + RESULT + "'");
        assertRefused(database, "UPDATE review_check SET replaced_at=NULL WHERE id='" + RESULT + "'", "stays replaced");
        assertRefused(database, "UPDATE finding SET statement=NULL WHERE check_id='" + RESULT + "'", "immutable");
        assertRefused(database, "UPDATE problem SET key='other' WHERE id='" + PROBLEM + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET quote='Other' WHERE check_id='" + RESULT + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET path='a' WHERE check_id='" + RESULT + "'", "immutable");
        PracticeMigrationFixture.execute(database, "UPDATE evidence SET quote=NULL WHERE check_id='" + RESULT + "'");
        assertRefused(database, "UPDATE evidence SET quote='Retry' WHERE check_id='" + RESULT + "'", "immutable");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldAcceptASearchOnlyForTheProblemItSupports(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        var insert = "BEGIN; " + NativePracticeFixture.insertResult("NOT_MET", "NULL") + ";"
                + NativePracticeFixture.insertProblem(PROBLEM, 0, "MINOR", """
                        {"type":"state","explanation":"No issue","search":{"lookedFor":"issue","boundary":"Title","consulted":["scm.issue.core"]}}\
                        """, null);
        var second = "00000000-0000-0000-0000-000000978032";
        var basis = "{\"type\":\"state\",\"explanation\":\"Missing purpose\"}";
        assertRefused(
                database,
                insert + NativePracticeFixture.insertProblem(second, 1, "MAJOR", basis, null) + "COMMIT",
                "incomplete problem proof");
        assertRefused(
                database, insert.replace("\"issue\"", "{\"text\":\"issue\"}") + "COMMIT", "incomplete problem proof");
        assertRefused(database, insert.replace("\"Title\"", "7") + "COMMIT", "incomplete problem proof");
        PracticeMigrationFixture.execute(
                database, insert + NativePracticeFixture.insertProblem(second, 1, "MAJOR", basis, "text") + "COMMIT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRejectCrossTenantParentsAndAnotherVersion(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database,
                        "INSERT INTO item(workspace_id,kind,parent_id,source_id) SELECT 978002,'scm.pull_request_review',item_id,42"
                                + " FROM review WHERE id='"
                                + REVIEW + "'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("parent must already exist");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database,
                        NativePracticeFixture.insertResult("MET", "'{}'")
                                .replace("item_version,978003", "'wrong-version',978003")))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("frozen review assignment");
    }

    @Test
    void shouldRefuseASecondResultOfOneTarget() {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = NativePracticeFixture.insertResult("MET", "'{}'")
                .replace("recorded_at)", "recorded_at,target_id)")
                .replace("now() FROM", "now(),'00000000-0000-0000-0000-000000978041' FROM");
        PracticeMigrationFixture.execute(database, insert);
        assertRefused(database, insert.replace(RESULT, "00000000-0000-0000-0000-000000978022"), "uk_check_target");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepMigratedHistoryButRefuseANewResultWithItsEvidenceVersion(String context) throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase(context);
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT (count(*) > 0)::text FROM review_check WHERE evidence_version=0"))
                .containsExactly("true");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,
                about_account_id,about_role,outcome,summary,explanation,facts,evidence_version,recorded_at)
            SELECT gen_random_uuid(),workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,
                about_account_id,about_role,outcome,summary,explanation,facts,evidence_version,recorded_at
            FROM review_check WHERE evidence_version=0 LIMIT 1
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("new results require evidence version 1");
    }

    private static void assertRefused(TestDatabase database, String sql, String message) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, sql))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining(message);
    }
}
