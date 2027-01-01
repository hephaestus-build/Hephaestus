package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeSchemaDatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldInstallTheFinalSchemaWhenTheDatabaseIsEmpty(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "practice_schema_" + UUID.randomUUID().toString().replace("-", ""));
        PostgreSQLTestContainer.migrateDatabase(database, context);
        assertThat(
                        PracticeDatabase.column(
                                database,
                                "SELECT conname FROM pg_constraint WHERE connamespace='public'::regnamespace AND NOT convalidated"))
                .isEmpty();
        assertThat(
                        PracticeDatabase.column(
                                database,
                                "SELECT count(*)::text FROM information_schema.tables WHERE table_schema='public' AND"
                                        + " table_name IN"
                                        + " ('item','item_event','review','review_practice','review_item','review_check','problem','check_mark','membership','identity','identity_restriction','feedback','text_source','feedback_copy','feedback_decision','feedback_response','practice_version','catalog_entry')"))
                .containsExactly("18");
        assertThat(
                        PracticeDatabase.column(
                                database,
                                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid='public.review_check'::regclass AND contype='f' AND confrelid='public.practice_version'::regclass"))
                .containsExactly(
                        "FOREIGN KEY (practice_version_id, practice_id, workspace_id) REFERENCES practice_version(id,"
                                + " practice_id, workspace_id) ON DELETE RESTRICT");
        assertThat(PracticeDatabase.column(
                        database,
                        "SELECT column_name || '|' || is_generated FROM information_schema.columns WHERE"
                                + " table_schema='public' AND table_name='practice_version' AND column_name IN"
                                + " ('name','review_digest') ORDER BY column_name"))
                .containsExactly("name|ALWAYS", "review_digest|ALWAYS");
        assertThat(PracticeDatabase.column(
                        database,
                        "SELECT (count(*)=1)::text FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid WHERE"
                                + " c.relname='uk_problem_subject' AND"
                                + " i.indnullsnotdistinct"))
                .containsExactly("true");
        assertThat(PracticeDatabase.column(
                        database,
                        "SELECT count(*)::text FROM information_schema.columns WHERE table_schema IN ('github','gitlab') AND"
                                + " table_name IN ('repository','project','issue','review','approval') AND"
                                + " column_name='workspace_id'"))
                .containsExactly("0");
    }
}
