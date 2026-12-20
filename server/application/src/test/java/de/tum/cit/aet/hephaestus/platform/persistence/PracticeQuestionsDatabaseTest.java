package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The database keeps a practice's current definition complete (`practice_definition_complete`). The questions replace
 * the free review, so a definition that asks them has no scan and no script of its own. Each refusal is checked against
 * the same definition without questions, which the database accepts.
 */
@Tag("database")
class PracticeQuestionsDatabaseTest {

    private static final String QUESTIONS = """
            '[{"key":"names-change","text":"Does the title name the change?"}]'""";
    private static final String SCRIPT = "jsonb_set(v.definition,'{script}','\"export default {};\"')";
    private static final String SCAN = """
            jsonb_set(v.definition,'{scan}','{"itemKind":"scm.file","include":["**/*"],"exclude":[],"context":[],\
            "reads":{"contract":"3.0.0","sources":[{"source":"scm.repository.tree","need":"COMPLETE"}]}}')""";

    @Test
    void shouldKeepADefinitionThatAsksQuestionsCurrent() {
        var database = NativePracticeFixture.resultParent("prod");

        assertThatNoException().isThrownBy(() -> makeCurrent(database, 2, withQuestions("v.definition")));
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT current_version_id::text FROM practice WHERE id=978004"))
                .containsExactly(String.valueOf(versionId(2)));
    }

    @Test
    void shouldRefuseQuestionsInADefinitionWithItsOwnScript() {
        var database = NativePracticeFixture.resultParent("prod");
        makeCurrent(database, 2, SCRIPT);

        assertThatThrownBy(() -> makeCurrent(database, 3, withQuestions(SCRIPT)))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("current practice definition is incomplete");
    }

    @Test
    void shouldRefuseQuestionsInADefinitionThatScansFiles() {
        var database = NativePracticeFixture.resultParent("prod");
        makeCurrent(database, 2, SCAN);

        assertThatThrownBy(() -> makeCurrent(database, 3, withQuestions(SCAN)))
                .hasRootCauseInstanceOf(SQLException.class)
                .hasMessageContaining("current practice definition is incomplete");
    }

    private static String withQuestions(String definition) {
        return definition + " || jsonb_build_object('questions'," + QUESTIONS + "::jsonb)";
    }

    private static int versionId(int number) {
        return 979_000 + number;
    }

    /**
     * Saves a version of the fixture practice whose definition is the SQL expression {@code definition} over its first
     * version {@code v}, and makes it current, where the database checks it.
     */
    private static void makeCurrent(TestDatabase database, int number, String definition) {
        PracticeMigrationFixture.execute(
                database, """
                BEGIN;
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                SELECT %d,v.workspace_id,v.practice_id,%d,%s FROM practice_version v WHERE v.id=978005;
                UPDATE practice SET current_version_id=%d WHERE id=978004;
                COMMIT;
                """.formatted(versionId(number), number, definition, versionId(number)));
    }
}
