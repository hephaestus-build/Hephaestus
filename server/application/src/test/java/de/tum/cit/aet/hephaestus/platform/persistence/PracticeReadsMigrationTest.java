package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class PracticeReadsMigrationTest {
    private static final String CHANGELOG = "-refactor-practices-one-source-contract.xml";

    // Standings and trends group the results of a practice by meaning and time. Going well uses its guidance.
    private static final String HISTORY = """
            SELECT jsonb_build_array('version', to_jsonb(v) - 'review_digest' - 'definition',
                v.definition #- '{reads,contract}' #- '{scan,reads,contract}')::text
            FROM practice_version v WHERE workspace_id IN (992101, 978860)
            UNION ALL SELECT jsonb_build_array('use', u)::text FROM practice_version_use u WHERE workspace_id IN (992101, 978860)
            UNION ALL SELECT jsonb_build_array('publication', p)::text FROM practice_version_publication p WHERE workspace_id IN (992101, 978860)
            UNION ALL SELECT jsonb_build_array('result', r)::text FROM result r WHERE workspace_id = 992101
            ORDER BY 1
            """;

    @Test
    void shouldKeepHistoryAndRefreshBothSetsOfReadsOnlyOnce() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        var seed = new ClassPathResource("db/cutover-seeds/practice-reads.seed.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        var expect = new ClassPathResource("db/cutover-seeds/practice-reads.expect.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        execute(database, seed);
        assertThatThrownBy(() -> execute(database, expect)).hasStackTraceContaining("kept a contract");
        var before = column(database, HISTORY);
        assertThat(before).anyMatch(row -> row != null && row.startsWith("[\"result\""));
        assertThat(column(database, """
                SELECT count(DISTINCT meaning_key) || '/' || count(DISTINCT review_digest)
                FROM practice_version WHERE id IN (978863, 978864)
                """)).containsExactly("2/2");

        var migration = "BEGIN;\n" + PracticeMigrationFixture.statement(CHANGELOG, 1) + "\nCOMMIT;";
        execute(database, migration);
        execute(database, expect);
        assertThat(column(database, HISTORY)).isEqualTo(before);
        assertThat(column(database, """
                SELECT id FROM practice_version WHERE workspace_id = 992101 AND
                  (definition #> '{reads,contract}' IS NOT NULL OR definition #> '{scan,reads,contract}' IS NOT NULL
                   OR review_digest <> public.practice_review_digest(definition))
                """)).isEmpty();
        var mapper = JsonMapper.builder().build();
        var retired = mapper.readValue(stored(database, 978862), PracticeDefinition.class);
        assertThat(retired.reads().sources().getFirst().source().value()).isEqualTo("workspace.project-inventory");
        var current = mapper.readValue(stored(database, 978864), PracticeDefinition.class);
        var missing =
                UncapturableReads.of(new ClasspathSourceCatalogRegistry(mapper), current.reads(), "scm.pull_request");
        assertThat(Objects.requireNonNull(missing).sources())
                .isEqualTo(current.reads().sources());

        var rows = """
                SELECT xmin::text FROM practice_version WHERE workspace_id IN (978860, 992101)
                UNION ALL SELECT xmin::text FROM practice WHERE workspace_id = 978860
                UNION ALL SELECT xmin::text FROM catalog_entry WHERE slug IN ('read-document', 'local-document')
                ORDER BY 1
                """;
        var first = column(database, rows);
        execute(database, migration);
        execute(database, expect);
        assertThat(column(database, rows)).isEqualTo(first);
        assertThat(column(database, HISTORY)).isEqualTo(before);
        assertThatThrownBy(() -> execute(database, """
                UPDATE practice_version SET definition = definition || '{"criteria":"Changed."}' WHERE id = 978864
                """)).hasStackTraceContaining("practice versions are immutable");
    }

    private static String stored(TestDatabase database, long id) {
        return Objects.requireNonNull(column(database, "SELECT definition::text FROM practice_version WHERE id = " + id)
                .getFirst());
    }
}
