package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.practices.catalog.ShippedCatalogFixture;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.reviews.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.result.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.TrendDirection;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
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
    void shouldStoreTheSameDefinitionForBothVersionsOnTheNewSchema() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        execute(database, resource("seed"));
        execute(database, resource("expect"));
        assertThat(stored(database, 978863)).isEqualTo(stored(database, 978864));
    }

    private static String resource(String part) throws Exception {
        return new ClassPathResource("db/cutover-seeds/practice-reads." + part + ".sql")
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void shouldKeepHistoryAndRefreshBothSetsOfReadsOnlyOnce() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        execute(database, resource("seed"));
        var jdbc = new JdbcTemplate(PracticeMigrationFixture.dataSource(database));
        var shipped = adoptShippedPractice(jdbc);
        var expect = resource("expect");
        // Give three released results different contexts. Only the fixture setup bypasses the version guard.
        execute(database, """
                BEGIN;
                SET LOCAL session_replication_role = replica;
                UPDATE practice_version SET definition = jsonb_set(definition, '{scan}',
                    (SELECT definition->'scan' FROM practice_version WHERE id = 978864)) WHERE id = 992511;
                UPDATE practice p SET catalog_slug = p.slug,
                    catalog_base = jsonb_build_object('kind', p.kind, 'definition', v.definition, 'groupSlug', NULL)
                    FROM practice_version v WHERE p.id = 992506 AND v.id = 992516;
                COMMIT;
                """);
        var standings = standings(database);
        assertThat(standings).extracting(Reading::context).containsExactly("scan", "item", "catalog");
        assertThat(standings)
                .extracting(Reading::standing)
                .containsExactly(PracticeStanding.STRENGTH, PracticeStanding.MIXED, PracticeStanding.MIXED);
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
        assertCatalogCopies(jdbc, shipped);
        assertThat(standings(database)).isEqualTo(standings);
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

    private static CatalogPracticeDocument adoptShippedPractice(JdbcTemplate jdbc) {
        var entry = ShippedCatalogFixture.LOADER.catalog().practices().stream()
                .filter(item -> item.definition().definition().scan() != null
                        && item.definition().workflow() == null)
                .findFirst()
                .orElseThrow();
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (978870, 'adoptions', 'Adoptions', 'adoptions', 'ORG', 'ACTIVE')
                """);
        jdbc.update("""
                INSERT INTO catalog_entry(entry_type, slug, kind, definition, base)
                SELECT 'PRACTICE', ?, doc->>'kind', doc - 'kind', doc
                FROM (SELECT jsonb_set(jsonb_set(?::jsonb, '{definition,reads,contract}', '"3.0.0"'),
                    '{definition,scan,reads,contract}', '"3.0.0"') AS doc) shipped
                """, entry.slug(), JsonMapper.builder().build().writeValueAsString(entry.definition()));
        jdbc.update("""
                WITH copies AS (
                    INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, catalog_slug, catalog_base)
                    SELECT n, 978870, scenario, e.kind, n, e.slug,
                        CASE WHEN scenario = 'behind' THEN jsonb_set(e.base, '{definition,criteria}', '"Earlier criteria."')
                             ELSE e.base END
                    FROM catalog_entry e CROSS JOIN (VALUES (978871,'unchanged'), (978872,'edited'), (978873,'behind')) AS cases(n,scenario)
                    WHERE e.entry_type = 'PRACTICE' AND e.slug = ?
                    RETURNING id, workspace_id, slug, catalog_base
                )
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition)
                SELECT id, workspace_id, id, 1, CASE WHEN slug = 'edited'
                    THEN jsonb_set(catalog_base->'definition', '{criteria}', '"Local criteria."')
                    ELSE catalog_base->'definition' END FROM copies
                """, entry.slug());
        return entry.definition();
    }

    private record Adoption(String slug, PracticeDefinition current, CatalogPracticeDocument base) {}

    private static void assertCatalogCopies(JdbcTemplate jdbc, CatalogPracticeDocument shipped) {
        var mapper = JsonMapper.builder().build();
        var offered = shipped.definition();
        var earlier = offered.withCriteria("Earlier criteria.");
        var copies = jdbc.query(
                """
                SELECT p.slug, v.definition, p.catalog_base
                FROM practice p JOIN practice_version v ON v.workspace_id = p.workspace_id AND v.id = p.current_version_id
                JOIN catalog_entry e ON e.entry_type = 'PRACTICE' AND e.slug = p.catalog_slug
                CROSS JOIN (SELECT ?::jsonb AS doc) shipped
                WHERE p.workspace_id = 978870 AND e.base = doc AND e.definition = doc - 'kind'
                  AND v.review_digest = public.practice_review_digest(v.definition)
                  AND (v.review_digest = public.practice_review_digest(doc->'definition')) = (p.slug = 'unchanged')
                  AND (public.practice_review_digest(p.catalog_base->'definition') =
                       public.practice_review_digest(e.definition->'definition')) = (p.slug <> 'behind')
                ORDER BY p.id
                """,
                (row, index) -> new Adoption(
                        row.getString("slug"),
                        mapper.readValue(row.getString("definition"), PracticeDefinition.class),
                        mapper.readValue(row.getString("catalog_base"), CatalogPracticeDocument.class)),
                mapper.writeValueAsString(shipped));
        assertThat(copies)
                .containsExactly(
                        new Adoption("unchanged", offered, shipped),
                        new Adoption("edited", offered.withCriteria("Local criteria."), shipped),
                        new Adoption(
                                "behind",
                                earlier,
                                new CatalogPracticeDocument(shipped.kind(), shipped.groupSlug(), earlier)));
    }

    private record Reading(
            String context,
            long meaningKey,
            PracticeStanding standing,
            TrendDirection trend,
            @Nullable String goingWell,
            ResultOutcome outcome) {}

    private static List<Reading> standings(TestDatabase database) {
        var trends = new PracticeTrendService(new TrendProperties(), Clock.systemUTC());
        return new JdbcTemplate(PracticeMigrationFixture.dataSource(database)).query("""
                SELECT CASE WHEN p.catalog_base IS NOT NULL THEN 'catalog'
                            WHEN v.definition->'scan' = 'null' THEN 'item' ELSE 'scan' END AS context,
                       v.meaning_key, v.definition #>> '{guidance,goingWell}' AS going_well,
                       r.item_id, r.item_kind, r.review_id, r.recorded_at, r.outcome
                FROM result r JOIN practice_version v ON v.workspace_id = r.workspace_id AND v.id = r.practice_version_id
                JOIN practice p ON p.workspace_id = v.workspace_id AND p.id = v.practice_id
                WHERE r.workspace_id = 992101 AND r.id IN ('00000000-0000-0000-0000-000000992521',
                    '00000000-0000-0000-0000-000000992524', '00000000-0000-0000-0000-000000992526')
                ORDER BY v.id
                """, (row, index) -> {
            var outcome = ResultOutcome.valueOf(row.getString("outcome"));
            var view = ReviewTestData.view(
                    row.getLong("item_id"),
                    row.getObject("review_id", UUID.class),
                    row.getTimestamp("recorded_at").toInstant(),
                    new ItemKind(row.getString("item_kind")),
                    outcome);
            var trend = trends.calculateSelectedPractice(List.of(view), Instant.EPOCH);
            var share = trend.recentMetShare(trends.standingWindow(), 0.4).orElseThrow();
            return new Reading(
                    row.getString("context"),
                    row.getLong("meaning_key"),
                    StandingScale.classify(share),
                    trend.direction(),
                    row.getString("going_well"),
                    outcome);
        });
    }

    private static String stored(TestDatabase database, long id) {
        return Objects.requireNonNull(column(database, "SELECT definition::text FROM practice_version WHERE id = " + id)
                .getFirst());
    }
}
