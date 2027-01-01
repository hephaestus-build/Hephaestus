package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class CheckConstraintDatabaseTest {
    private static final String REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String CHECK = "00000000-0000-0000-0000-000000978021";
    private static final String PROBLEM = "00000000-0000-0000-0000-000000978031";

    @Test
    void shouldAdmitChecksFromTheFrozenAssignment() throws Exception {
        // Check admission must use the frozen assignment even when the item or practice has changed.
        var database = PracticeDatabase.withHistory("prod");
        assertThat(PracticeDatabase.column(database, """
                SELECT pg_get_functiondef(tgfoid) FROM pg_trigger
                WHERE tgrelid = 'public.review_check'::regclass AND tgname = 'result_insert'
                """))
                .singleElement()
                .asString()
                .doesNotContainPattern("(?i)\\b(?:FROM|JOIN)\\s+(?:public\\.)?(?:item|practice_version)\\b");
    }

    @Test
    void shouldRejectChecksOutsideThePinnedReview() {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = NativePracticeFixture.insertCheck("MET", "'{}'");
        assertThatThrownBy(() -> PracticeDatabase.execute(
                        database, insert.replace("workspace_id,id,978004", "978002,id,978004")))
                .hasMessageContaining("result review is outside workspace");
        assertThatThrownBy(() -> PracticeDatabase.execute(database, insert.replace("978004,978005", "978004,978099")))
                .hasMessageContaining("result does not match pinned practice version");
        PracticeDatabase.execute(database, """
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
            VALUES('00000000-0000-0000-0000-000000978012',978001,978006,'github.pull_request','TRIAL','native-v1',
                   'TRIAL',now(),'ITEM_REVISION','OPERATIONAL')
            """);
        assertThatThrownBy(() -> PracticeDatabase.execute(
                        database, insert.replace(REVIEW, "00000000-0000-0000-0000-000000978012")))
                .hasMessageContaining("a trial review has no results");

        // Match the assignment but disagree with the review. The assignment is immutable, so its guard is off here.
        PracticeDatabase.execute(
                database,
                "ALTER TABLE review_item DISABLE TRIGGER USER; UPDATE review_item SET item_version='other' WHERE review_id='"
                        + REVIEW + "'; ALTER TABLE review_item ENABLE TRIGGER USER");
        assertThatThrownBy(() ->
                        PracticeDatabase.execute(database, insert.replace("item_version,978003", "'other',978003")))
                .hasMessageContaining("item result differs from review scope/version");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldAcceptANotMetCheckOnlyWithItsProblemsAndRefuseEachChange(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        assertRefused(database, NativePracticeFixture.insertCheck("NOT_MET", "NULL"), "invalid problem count");
        assertRefused(database, NativePracticeFixture.insertCheck("MET", "'[]'"), "ck_check_facts_type");
        assertRefused(
                database, NativePracticeFixture.insertCheck("COULD_NOT_DETERMINE", "NULL"), "ck_result_open_questions");
        var problem = NativePracticeFixture.insertProblem(PROBLEM, 0, "MINOR", "{}", "Retry");
        assertRefused(
                database,
                "BEGIN; " + NativePracticeFixture.insertCheck("MET", "'{}'") + ";" + problem + "COMMIT",
                "invalid problem count");
        PracticeDatabase.execute(
                database, "BEGIN; " + NativePracticeFixture.insertCheck("NOT_MET", "NULL") + ";" + problem + "COMMIT");

        assertRefused(database, "DELETE FROM finding WHERE check_id='" + CHECK + "'", "invalid problem count");
        assertRefused(database, "DELETE FROM evidence WHERE check_id='" + CHECK + "'", "incomplete problem proof");
        assertRefused(
                database, "UPDATE review_check SET summary='Rewrite the claim' WHERE id='" + CHECK + "'", "immutable");
        PracticeDatabase.execute(database, "UPDATE review_check SET replaced_at=recorded_at WHERE id='" + CHECK + "'");
        assertRefused(database, "UPDATE review_check SET replaced_at=NULL WHERE id='" + CHECK + "'", "stays replaced");
        assertRefused(database, "UPDATE finding SET statement=NULL WHERE check_id='" + CHECK + "'", "immutable");
        assertRefused(database, "UPDATE problem SET key='other' WHERE id='" + PROBLEM + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET quote='Other' WHERE check_id='" + CHECK + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET path='a' WHERE check_id='" + CHECK + "'", "immutable");
        PracticeDatabase.execute(database, "UPDATE evidence SET quote=NULL WHERE check_id='" + CHECK + "'");
        assertRefused(database, "UPDATE evidence SET quote='Retry' WHERE check_id='" + CHECK + "'", "immutable");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldAcceptASearchOnlyForTheProblemItSupports(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        var insert = "BEGIN; " + NativePracticeFixture.insertCheck("NOT_MET", "NULL") + ";"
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
        PracticeDatabase.execute(
                database, insert + NativePracticeFixture.insertProblem(second, 1, "MAJOR", basis, "text") + "COMMIT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRejectCrossTenantParentsAndAnotherVersion(String context) throws Exception {
        var database = NativePracticeFixture.checkParent(context);
        PracticeDatabase.execute(database, """
            INSERT INTO item(id,workspace_id,kind,server_id,source_tool,native_id)
            VALUES(978009,978002,'github.repository',978007,'GITHUB','43')
            """);
        assertThatThrownBy(
                        () -> PracticeDatabase.execute(
                                database,
                                "UPDATE item_connection SET parent_item_id=978009 WHERE workspace_id=978001 AND connection_id=978008 AND item_id=978006"))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("fk_item_connection_parent");
        assertThatThrownBy(() -> PracticeDatabase.execute(
                        database,
                        NativePracticeFixture.insertCheck("MET", "'{}'")
                                .replace("item_version,978003", "'wrong-version',978003")))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("frozen review assignment");
    }

    @Test
    void shouldReadOnlyTheIdOfANumberedKindAsANumber() throws Exception {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = """
            INSERT INTO item(id,workspace_id,kind,server_id,source_tool,native_id)
            VALUES(978010,978002,'%s',978007,'GITHUB','%s')
            """;
        PracticeDatabase.execute(database, insert.formatted("github.pull_request", "44"));
        PracticeDatabase.execute(
                database, insert.replace("978010", "978011").formatted("github.discussion", "D_kwDOAbc"));
        PracticeDatabase.execute(
                database, insert.replace("978010", "978012").formatted("github.project", "PVT_kwDOAbc"));
        // No list has the kind, so its ID stays text.
        PracticeDatabase.execute(database, insert.replace("978010", "978013").formatted("github.later", "45"));

        assertThat(
                        PracticeDatabase.column(
                                database,
                                "SELECT coalesce(native_number::text,'none') FROM item WHERE id BETWEEN 978010 AND 978013 ORDER BY id"))
                .isEqualTo(List.of("44", "none", "none", "none"));
        assertRefused(
                database,
                insert.replace("978010", "978014").formatted("github.pull_request", "PR_kwDOAbc"),
                "invalid input syntax for type bigint");
    }

    @Test
    void shouldRefuseASecondCheckOfOneTarget() {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = NativePracticeFixture.insertCheck("MET", "'{}'")
                .replace("recorded_at)", "recorded_at,target_id)")
                .replace("now() FROM", "now(),'00000000-0000-0000-0000-000000978041' FROM");
        PracticeDatabase.execute(database, insert);
        assertRefused(database, insert.replace(CHECK, "00000000-0000-0000-0000-000000978022"), "uk_check_target");
    }

    private static void assertRefused(TestDatabase database, String sql, String message) {
        assertThatThrownBy(() -> PracticeDatabase.execute(database, sql))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining(message);
    }
}
