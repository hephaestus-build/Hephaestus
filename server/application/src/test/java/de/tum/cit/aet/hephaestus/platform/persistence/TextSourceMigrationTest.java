package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class TextSourceMigrationTest {
    private static final String MIGRATION = "-refactor-one-table-for-the-sources-of-a-text.xml";
    private static final String DIGEST = "SELECT feedback_content_digest('00000000-0000-0000-0000-000000976841')";

    @Test
    void shouldSelectTheSameAnswersForErasureAndTheSameCitationsForExport() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "sources_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", MIGRATION);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.withTheToolOfItems(database, sql("seed")));
        String readers = """
            SELECT e.text FROM conversation_entry e JOIN %s b ON b.workspace_id=e.workspace_id AND b.basis_id=e.basis_id
            WHERE e.workspace_id=976801 AND b.source_kind='ENTRY' AND b.%s='00000000-0000-0000-0000-000000976852'
            """;
        String exported = """
            SELECT jsonb_build_array(id,workspace_id,feedback_id,person_account_id,result_id,problem_id,ordinal)::text
            FROM %s WHERE workspace_id=976801 AND person_account_id=976803 ORDER BY id
            """;
        var before = PracticeMigrationFixture.column(database, readers.formatted("basis_edge", "source_id"));
        var citations = PracticeMigrationFixture.column(database, exported.formatted("feedback_basis"));
        assertThat(before).containsExactly("Read the first answer.");
        assertThat(citations).hasSize(1);
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        assertThat(PracticeMigrationFixture.column(database, readers.formatted("text_source", "entry_id")))
                .isEqualTo(before);
        assertThat(PracticeMigrationFixture.column(database, exported.formatted("text_source")))
                .isEqualTo(citations);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheSourcesAndTheDigestOfTheFeedback(boolean current) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "sources_" + UUID.randomUUID().toString().replace("-", ""));
        if (current) PostgreSQLTestContainer.migrateDatabase(database, "prod");
        else PracticeMigrationFixture.upgradeBefore(database, "prod", MIGRATION);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.withTheToolOfItems(database, sql("seed")));
        var digest = PracticeMigrationFixture.column(database, DIGEST);
        assertThat(digest).singleElement().isNotNull();
        if (!current) PracticeMigrationFixture.execute(database, """
            INSERT INTO basis_source_edge(workspace_id,basis_id,turn_id,source_kind,source_id,via,file,source_revision)
            SELECT workspace_id,basis_id,turn_id,'RESULT',33,'FETCH','','00000000-0000-0000-0000-000000000021'
            FROM basis_source_edge WHERE workspace_id=976801 AND via='LOAD'
            """);

        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(database, sql("expect"));
        assertThat(PracticeMigrationFixture.column(database, DIGEST)).isEqualTo(digest);
        if (!current)
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT source_id FROM text_source WHERE workspace_id=976801 AND source_kind='RESULT'
                  AND turn_id IS NOT NULL AND source_revision IS NULL
                """))
                    .containsExactly("00000000-0000-0000-0000-000000000021");
        PracticeMigrationFixture.execute(
                database, "DELETE FROM conversation_entry WHERE id='00000000-0000-0000-0000-000000976852'");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT source_kind FROM text_source WHERE workspace_id=976801 AND basis_id='00000000-0000-0000-0000-000000976860'
                """))
                .containsExactlyInAnyOrderElementsOf(
                        current
                                ? List.of("OUTLINE_DOCUMENT", "OUTLINE_DOCUMENT", "REPOSITORY")
                                : List.of("OUTLINE_DOCUMENT", "OUTLINE_DOCUMENT", "REPOSITORY", "RESULT"));
    }

    private static String sql(String part) throws IOException {
        try (var input = Objects.requireNonNull(
                TextSourceMigrationTest.class.getResourceAsStream("/db/cutover-seeds/text-sources." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
