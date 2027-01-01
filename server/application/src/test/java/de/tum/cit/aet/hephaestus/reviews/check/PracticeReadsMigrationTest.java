package de.tum.cit.aet.hephaestus.reviews.check;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.practices.catalog.ShippedCatalogFixture;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.practices.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.reviews.check.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.check.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.TrendDirection;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("database")
class PracticeReadsMigrationTest {
    private static final String CHANGELOG = "-refactor-practices-one-source-contract.xml";

    // Standings and trends group the checks of a practice by meaning and time. Going well uses its guidance.
    private static final String HISTORY = """
            SELECT jsonb_build_array('version', to_jsonb(v) - 'review_digest' - 'definition',
                v.definition #- '{reads,contract}' #- '{scan,reads,contract}')::text
            FROM practice_version v WHERE workspace_id IN (992101, 978860, 978870)
            UNION ALL SELECT jsonb_build_array('use', u)::text FROM practice_version_use u WHERE workspace_id IN (992101, 978860, 978870)
            UNION ALL SELECT jsonb_build_array('publication', p)::text FROM practice_version_publication p WHERE workspace_id IN (992101, 978860, 978870)
            UNION ALL SELECT jsonb_build_array('check', r)::text FROM review_check r WHERE workspace_id = 992101
            ORDER BY 1
            """;

    @Test
    void shouldStoreTheSameDefinitionForBothVersionsOnTheNewSchema() throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase("prod");
        execute(database, resource("seed"));
        execute(database, resource("expect"));
        assertThat(stored(database, 978863)).isEqualTo(stored(database, 978864));
        // The rule for file extensions arrives after the change set that the other test stops at.
        assertThat(column(database, """
                SELECT extension.names || ' ' || public.practice_definition_complete(
                    jsonb_set(v.definition, '{reads,extensions}', extension.names::jsonb))
                FROM practice_version v, (VALUES ('[".ts"]'), ('["ts"]')) extension(names)
                WHERE v.id = 978864
                """)).containsExactlyInAnyOrder("[\".ts\"] true", "[\"ts\"] false");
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
        var shipped = new TreeMap<String, CatalogPracticeDocument>();
        ShippedCatalogFixture.LOADER
                .catalog()
                .practices()
                .forEach(entry -> shipped.put(entry.slug(), withoutExtensions(entry.definition())));
        var example = shipped.firstEntry();
        adoptShippedPractices(jdbc, shipped, example.getKey());
        var expect = resource("expect");
        // Give three released checks different contexts. Only the fixture setup bypasses the version guard.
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
        assertThat(before).anyMatch(row -> row != null && row.startsWith("[\"check\""));
        assertThat(column(database, """
                SELECT count(DISTINCT meaning_key) || '/' || count(DISTINCT review_digest)
                FROM practice_version WHERE id IN (978863, 978864)
                """)).containsExactly("2/2");

        var migration = "BEGIN;\n" + PracticeMigrationFixture.statement(CHANGELOG, 1) + "\nCOMMIT;";
        execute(database, migration);
        execute(database, expect);
        assertCatalogCopies(jdbc, shipped, example.getValue());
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
        var sources = new ClasspathSourceCatalogRegistry(mapper);
        var missing = UncapturableReads.of(sources, retired.reads(), "scm.pull_request");
        assertThat(Objects.requireNonNull(missing).sources())
                .isEqualTo(retired.reads().sources());

        var validator = new PracticeDefinitionValidator(
                sources, new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor())));
        var validated = jdbc.query("""
                SELECT slug, kind, definition #- '{definition,scan}' AS definition FROM catalog_entry
                WHERE entry_type = 'PRACTICE' AND slug IN ('read-document', 'local-document')
                """, (row, index) -> {
            var content = mapper.readValue(row.getString("definition"), CatalogPracticeDocument.Content.class);
            validator.validate(new ItemKind(row.getString("kind")), content.definition());
            return row.getString("slug");
        });
        assertThat(validated).containsExactlyInAnyOrder("read-document", "local-document");

        var rows = """
                SELECT xmin::text FROM practice_version WHERE workspace_id IN (978860, 992101, 978870)
                UNION ALL SELECT xmin::text FROM practice WHERE workspace_id IN (978860, 978870)
                UNION ALL SELECT xmin::text FROM catalog_entry WHERE entry_type = 'PRACTICE'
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

    private static void adoptShippedPractices(
            JdbcTemplate jdbc, Map<String, CatalogPracticeDocument> shipped, String example) {
        var mapper = JsonMapper.builder().build();
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (978870, 'adoptions', 'Adoptions', 'adoptions', 'ORG', 'ACTIVE')
                """);
        var workflows = new ArrayList<Object[]>();
        for (var document : shipped.values()) {
            var workflow = document.workflow();
            if (workflow != null)
                workflows.add(
                        new Object[] {workflow.key(), workflow.digest(), mapper.writeValueAsString(workflow.files())});
        }
        jdbc.batchUpdate("""
                INSERT INTO workflow_version(workspace_id, workflow_key, version, digest, files, created_at)
                VALUES (978870, ?, 1, ?, ?::jsonb, now())
                """, workflows);
        jdbc.update("""
                WITH pinned AS (
                    SELECT slug, jsonb_set(jsonb_set(doc, '{definition,scan}', 'null'),
                        '{definition,reads,contract}', '"3.0.0"') AS doc
                    FROM jsonb_each(?::jsonb) AS shipped(slug, doc)
                ), offers AS (
                    INSERT INTO catalog_entry(entry_type, slug, kind, definition, base)
                    SELECT 'PRACTICE', slug, doc->>'kind', doc - 'kind', doc FROM pinned
                    RETURNING slug, kind, base
                ), cases AS (
                    SELECT 978870 + row_number() OVER (ORDER BY slug) AS id, slug, slug AS source FROM offers
                    UNION ALL VALUES (978868, 'edited', ?), (978869, 'behind', ?)
                ), copies AS (
                    INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, catalog_slug, catalog_base)
                    SELECT c.id, 978870, c.slug, e.kind, c.id, e.slug,
                        CASE WHEN c.slug = 'behind' THEN jsonb_set(e.base, '{definition,criteria}', '"Earlier criteria."')
                             ELSE e.base END
                    FROM cases c JOIN offers e ON e.slug = c.source
                    RETURNING id, workspace_id, slug, catalog_base
                )
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, workflow_version_id, workflow_practice_key)
                SELECT c.id, c.workspace_id, c.id, 1, CASE WHEN c.slug = 'edited'
                    THEN jsonb_set(c.catalog_base->'definition', '{criteria}', '"Local criteria."')
                    ELSE c.catalog_base->'definition' END, w.id, c.catalog_base #>> '{workflow,practiceKey}'
                FROM copies c LEFT JOIN workflow_version w ON w.workspace_id = c.workspace_id
                    AND w.workflow_key = c.catalog_base #>> '{workflow,key}'
                """, mapper.writeValueAsString(shipped), example, example);
    }

    /** The migrated release has no file extensions in a practice. */
    private static CatalogPracticeDocument withoutExtensions(CatalogPracticeDocument document) {
        var mapper = JsonMapper.builder().build();
        ObjectNode stored = mapper.valueToTree(document);
        ((ObjectNode) stored.path("definition").path("reads")).remove("extensions");
        return mapper.treeToValue(stored, CatalogPracticeDocument.class);
    }

    private record Adoption(String slug, PracticeDefinition current, CatalogPracticeDocument base) {}

    private static void assertCatalogCopies(
            JdbcTemplate jdbc, Map<String, CatalogPracticeDocument> shipped, CatalogPracticeDocument example) {
        var mapper = JsonMapper.builder().build();
        var copies = jdbc.query(
                """
                SELECT p.slug, v.definition - 'scan' AS definition, p.catalog_base #- '{definition,scan}' AS catalog_base
                FROM practice p JOIN practice_version v ON v.workspace_id = p.workspace_id AND v.id = p.current_version_id
                JOIN catalog_entry e ON e.entry_type = 'PRACTICE' AND e.slug = p.catalog_slug
                JOIN (SELECT key AS slug, jsonb_set(value, '{definition,scan}', 'null') AS doc FROM jsonb_each(?::jsonb)) shipped
                  ON shipped.slug = e.slug
                LEFT JOIN workflow_version w ON w.workspace_id = v.workspace_id AND w.id = v.workflow_version_id
                WHERE p.workspace_id = 978870 AND e.base = doc AND e.definition = doc - 'kind'
                  AND w.workflow_key IS NOT DISTINCT FROM doc #>> '{workflow,key}'
                  AND v.workflow_practice_key IS NOT DISTINCT FROM doc #>> '{workflow,practiceKey}'
                  AND w.files IS NOT DISTINCT FROM doc #> '{workflow,files}'
                  AND v.review_digest = public.practice_review_digest(v.definition)
                  AND (v.review_digest = public.practice_review_digest(doc->'definition')) = (p.slug = e.slug)
                  AND (public.practice_review_digest(p.catalog_base->'definition') =
                       public.practice_review_digest(e.definition->'definition')) = (p.slug <> 'behind')
                """,
                (row, index) -> new Adoption(
                        row.getString("slug"),
                        mapper.readValue(row.getString("definition"), PracticeDefinition.class),
                        mapper.readValue(row.getString("catalog_base"), CatalogPracticeDocument.class)),
                mapper.writeValueAsString(shipped));
        var expected = new ArrayList<Adoption>();
        shipped.forEach((slug, doc) -> expected.add(new Adoption(slug, doc.definition(), doc)));
        expected.add(new Adoption("edited", example.definition().withCriteria("Local criteria."), example));
        var earlier = example.definition().withCriteria("Earlier criteria.");
        expected.add(new Adoption(
                "behind",
                earlier,
                new CatalogPracticeDocument(example.kind(), example.groupSlug(), earlier, example.workflow())));
        assertThat(copies).containsExactlyInAnyOrderElementsOf(expected);
    }

    private record Reading(
            String context,
            long meaningKey,
            PracticeStanding standing,
            TrendDirection trend,
            @Nullable String goingWell,
            CheckOutcome outcome) {}

    private static List<Reading> standings(TestDatabase database) {
        var trends = new PracticeTrendService(new TrendProperties(), Clock.systemUTC());
        return new JdbcTemplate(PracticeMigrationFixture.dataSource(database)).query("""
                SELECT CASE WHEN p.catalog_base IS NOT NULL THEN 'catalog'
                            WHEN v.definition->'scan' = 'null' THEN 'item' ELSE 'scan' END AS context,
                       v.meaning_key, v.definition #>> '{guidance,goingWell}' AS going_well,
                       r.item_id, r.item_kind, r.review_id, r.recorded_at, r.outcome
                FROM review_check r JOIN practice_version v ON v.workspace_id = r.workspace_id AND v.id = r.practice_version_id
                JOIN practice p ON p.workspace_id = v.workspace_id AND p.id = v.practice_id
                WHERE r.workspace_id = 992101 AND r.id IN ('00000000-0000-0000-0000-000000992521',
                    '00000000-0000-0000-0000-000000992524', '00000000-0000-0000-0000-000000992526')
                ORDER BY v.id
                """, (row, index) -> {
            var outcome = CheckOutcome.valueOf(row.getString("outcome"));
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
        return Objects.requireNonNull(
                column(database, "SELECT (definition - 'scan')::text FROM practice_version WHERE id = " + id)
                        .getFirst());
    }
}
