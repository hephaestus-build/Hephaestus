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
                database,
                NativePracticeFixture.insertCheck("COULD_NOT_DETERMINE", "NULL"),
                "ck_result_open_questions");
        var problem = NativePracticeFixture.insertProblem(PROBLEM, 0, "MINOR", "{}", "Retry");
        assertRefused(
                database,
                "BEGIN; " + NativePracticeFixture.insertCheck("MET", "'{}'") + ";" + problem + "COMMIT",
                "invalid problem count");
        PracticeDatabase.execute(
                database, "BEGIN; " + NativePracticeFixture.insertCheck("NOT_MET", "NULL") + ";" + problem + "COMMIT");

        assertRefused(database, "DELETE FROM finding WHERE check_id='" + RESULT + "'", "invalid problem count");
        assertRefused(database, "DELETE FROM evidence WHERE check_id='" + RESULT + "'", "incomplete problem proof");
        assertRefused(
                database, "UPDATE review_check SET summary='Rewrite the claim' WHERE id='" + RESULT + "'", "immutable");
        PracticeDatabase.execute(database, "UPDATE review_check SET replaced_at=recorded_at WHERE id='" + RESULT + "'");
        assertRefused(database, "UPDATE review_check SET replaced_at=NULL WHERE id='" + RESULT + "'", "stays replaced");
        assertRefused(database, "UPDATE finding SET statement=NULL WHERE check_id='" + RESULT + "'", "immutable");
        assertRefused(database, "UPDATE problem SET key='other' WHERE id='" + PROBLEM + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET quote='Other' WHERE check_id='" + RESULT + "'", "immutable");
        assertRefused(database, "UPDATE evidence SET path='a' WHERE check_id='" + RESULT + "'", "immutable");
        PracticeDatabase.execute(database, "UPDATE evidence SET quote=NULL WHERE check_id='" + RESULT + "'");
        assertRefused(database, "UPDATE evidence SET quote='Retry' WHERE check_id='" + RESULT + "'", "immutable");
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
                BEGIN;
                SET LOCAL hephaestus.organization_id = '978000';
                INSERT INTO connection(id,workspace_id,kind,server_id,credentials_associated_data,state,config,server_url,origin)
                VALUES (978010,978001,'GITHUB',978007,gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}',
                        'https://github.com','https://github.com'),
                       (978009,978002,'GITHUB',978007,gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}',
                        'https://github.com','https://github.com');
                INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
                VALUES (978001,978010,978006,'GITHUB',978007);
                INSERT INTO item(id,workspace_id,kind,source_tool,server_id,native_id)
                VALUES (978008,978002,'github.pull_request_review','GITHUB',978007,'42');
                COMMIT
                """);
        assertThatThrownBy(() -> PracticeDatabase.execute(database, """
                        INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id,parent_item_id)
                        VALUES (978002,978009,978008,'GITHUB',978007,978006)
                        """))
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
    void shouldRefuseASecondCheckOfOneTarget() {
        var database = NativePracticeFixture.checkParent("prod");
        var insert = NativePracticeFixture.insertCheck("MET", "'{}'")
                .replace("recorded_at)", "recorded_at,target_id)")
                .replace("now() FROM", "now(),'00000000-0000-0000-0000-000000978041' FROM");
        PracticeDatabase.execute(database, insert);
        assertRefused(database, insert.replace(RESULT, "00000000-0000-0000-0000-000000978022"), "uk_check_target");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRequireEvidenceVersionOneOnInsert(String context) throws Exception {
        var database = PracticeDatabase.withHistory(context);
        assertThatThrownBy(() -> PracticeDatabase.execute(database, """
            INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,
                about_account_id,about_role,outcome,summary,explanation,facts,evidence_version,recorded_at)
            SELECT gen_random_uuid(),workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,
                about_account_id,about_role,outcome,summary,explanation,facts,0,recorded_at
            FROM review_check LIMIT 1
            """))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("new results require evidence version 1");
    }

    private static void assertRefused(TestDatabase database, String sql, String message) {
        assertThatThrownBy(() -> PracticeDatabase.execute(database, sql))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining(message);
    }
}
