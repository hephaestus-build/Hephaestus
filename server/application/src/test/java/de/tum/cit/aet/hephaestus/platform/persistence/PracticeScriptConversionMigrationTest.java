package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.catalog.ShippedCatalogFixture;
import de.tum.cit.aet.hephaestus.practices.files.ShippedPractices;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("database")
@ExtendWith(OutputCaptureExtension.class)
class PracticeScriptConversionMigrationTest {
    private static final String CHANGELOG = "-feat-convert-practice-scripts.xml";
    private static final String FLOOR = "20261219130606-move-all.xml";

    private static final String WORKSPACES = """
            SET session_replication_role = replica;
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (901, 'first-owner', 'First', 'first-owner', 'ORG', 'ACTIVE'),
                   (902, 'other-owner', 'Other', 'other-owner', 'ORG', 'ACTIVE'),
                   (903, 'third-owner', 'Third', 'third-owner', 'ORG', 'ACTIVE');
            """;

    /**
     * Practice 911 is an unchanged copy with an older version (920), a proposal (922) and a proposal with another script
     * (923). Practice 912 is a copy with another script, 913 has none, and 914 is a draft with a script of its own.
     * An instance admin wrote the script of the entry of 915, 916 and 917. Practice 915 has that script, 916 has an earlier
     * script of the admin, and 917 has the shipped script.
     */
    private static final String ROWS = WORKSPACES + """
            CREATE TEMP TABLE original AS SELECT '
            {"name":"Private name","reviewOn":{"events":[],"state":{}},"appliesWhen":null,"about":null,
             "reads":{"contract":"3.0.0","sources":[]},"reviewedBy":{"by":"NOBODY","humanReason":null,"limits":[]},
             "criteria":"Private prompt","script":null,"scan":null,"lineNotes":false,
             "guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}
            '::jsonb AS d;
            INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, state)
            VALUES (911, 901, 'our-copy', 'scm.pull_request', 921, 'ACTIVE'),
                   (912, 902, 'changed-copy', 'scm.pull_request', 931, 'ACTIVE'),
                   (913, 902, 'no-script', 'scm.pull_request', 941, 'ACTIVE'),
                   (914, 902, 'own-draft', 'scm.pull_request', 951, 'DRAFT'),
                   (915, 902, 'instance-script', 'scm.pull_request', 961, 'ACTIVE'),
                   (916, 901, 'earlier-instance-script', 'scm.pull_request', 971, 'ACTIVE'),
                   (917, 903, 'shipped-script', 'scm.pull_request', 981, 'ACTIVE');
            INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, tried)
            SELECT 920, 901, 911, 1, d || '{"script":"return 1;"}'::jsonb, false FROM original
            UNION ALL SELECT 921, 901, 911, 2, d || jsonb_build_object('script', E'one();\\r\\ntwo();\\r\\n'), false FROM original
            UNION ALL SELECT 922, 901, 911, 3,
                d || jsonb_build_object('script', E'one();\\ntwo();', 'criteria', 'Another prompt'), true FROM original
            UNION ALL SELECT 923, 901, 911, 4, d || '{"script":"return 4;"}'::jsonb, true FROM original
            UNION ALL SELECT 931, 902, 912, 1, d || '{"script":"return 5;"}'::jsonb, false FROM original
            UNION ALL SELECT 941, 902, 913, 1, d, false FROM original
            UNION ALL SELECT 951, 902, 914, 1, d || '{"script":"return 6;"}'::jsonb, false FROM original
            UNION ALL SELECT 961, 902, 915, 1, d || jsonb_build_object('script', E'return 7;\\r\\n'), false FROM original
            UNION ALL SELECT 971, 901, 916, 1, d || '{"script":"return 8;"}'::jsonb, false FROM original
            UNION ALL SELECT 981, 903, 917, 1, d || jsonb_build_object('script', E'one();\\ntwo();'), false FROM original;
            UPDATE practice SET catalog_slug = 'states-how-to-verify-the-change', catalog_base = (
                SELECT jsonb_build_object('kind', 'scm.pull_request', 'groupSlug', null, 'definition',
                    d || jsonb_build_object('script', E'one();\\ntwo();\\n')) FROM original)
            WHERE id IN (911, 912);
            UPDATE practice p SET catalog_slug = 'avoids-unsafe-panics-and-chosen-crashes',
                catalog_base = jsonb_set(c.catalog_base, '{definition,script}', v.definition->'script')
            FROM practice c, practice_version v WHERE p.id IN (915, 916, 917) AND v.id = p.current_version_id AND c.id = 911;
            INSERT INTO catalog_entry(entry_type, slug, kind, definition, base)
            SELECT 'PRACTICE', catalog_slug, kind, catalog_base - 'kind', catalog_base FROM practice WHERE id = 911
            UNION ALL SELECT 'PRACTICE', 'avoids-unsafe-panics-and-chosen-crashes', kind,
                jsonb_set(catalog_base - 'kind', '{definition,script}', '"return 7;"'), catalog_base
                FROM practice WHERE id = 911;
            INSERT INTO catalog_entry(entry_type, slug, position) VALUES ('PRACTICE', 'position-only', 2);
            """;

    private static final String VERSIONS =
            "SELECT to_jsonb(v)::text FROM practice_version v WHERE id >= 920 ORDER BY id";

    private static final String STATE = """
            SELECT xmin::text || to_jsonb(v)::text FROM practice_version v
            UNION ALL SELECT xmin::text || to_jsonb(p)::text FROM practice p
            UNION ALL SELECT xmin::text || to_jsonb(w)::text FROM workflow_version w
            UNION ALL SELECT xmin::text || to_jsonb(u)::text FROM practice_version_use u
            UNION ALL SELECT xmin::text || to_jsonb(q)::text FROM practice_version_publication q
            UNION ALL SELECT xmin::text || to_jsonb(c)::text FROM catalog_entry c
            UNION ALL SELECT xmin::text || to_jsonb(a)::text FROM config_audit_event a
            """;

    private static final String OBJECTS = """
            SELECT 'relation ' || relname FROM pg_class WHERE relnamespace = 'public'::regnamespace
            UNION ALL SELECT 'function ' || proname FROM pg_proc WHERE pronamespace = 'public'::regnamespace
            """;

    /** The query of docs/admin/upgrade.mdx § Before the switch. */
    private static String queryOfTheGuide() throws IOException {
        String guide = Files.readString(Path.of("../../docs/admin/upgrade.mdx"));
        int start = guide.indexOf("WITH script AS (");
        return guide.substring(start, guide.indexOf(";\nSQL\n", start));
    }

    @Test
    void shouldGiveOnlyAnUnchangedCopyANewVersionAndChangeNothingAgain() throws Exception {
        var db = TestDatabaseCleanup.createDatabase("script_conversion");
        PracticeMigrationFixture.upgradeBefore(db, "prod", FLOOR);
        execute(db, ROWS);
        PracticeMigrationFixture.upgradeBefore(migrationRole(db), "prod", CHANGELOG);
        var versions = column(db, VERSIONS);
        var objects = column(db, OBJECTS);
        String instanceBases = "SELECT catalog_base::text FROM practice WHERE id IN (915, 916) ORDER BY id";
        var before = column(db, instanceBases);
        var announced =
                column(db, "SELECT workspace_id || ':' || practice FROM (" + queryOfTheGuide() + ") listed ORDER BY 1");

        migrate(db);

        assertThat(announced)
                .as("the upgrade guide lists each practice that stops, and no other")
                .containsExactlyElementsOf(column(
                        db, "SELECT workspace_id || ':' || slug FROM practice WHERE state = 'STOPPED' ORDER BY 1"));
        assertThat(column(db, OBJECTS)).containsExactlyInAnyOrderElementsOf(objects);
        assertThat(column(db, VERSIONS)).isEqualTo(versions);
        assertThat(column(db, """
                SELECT concat_ws(':', v.practice_id, v.number, v.meaning_key, v.workflow_practice_key, w.workflow_key,
                    w.version, v.definition = jsonb_set(before.definition, '{script}', 'null'),
                    (v.identity_key, v.comparability_class)
                        IS NOT DISTINCT FROM (before.identity_key, before.comparability_class))
                FROM practice_version v
                JOIN practice p ON p.workspace_id = v.workspace_id AND p.current_version_id = v.id
                JOIN workflow_version w ON w.workspace_id = v.workspace_id AND w.id = v.workflow_version_id
                JOIN practice_version_publication q ON q.practice_version_id = v.id
                JOIN practice_version before ON before.id = q.compared_version_id
                WHERE v.id < 920 AND p.catalog_base#>>'{workflow,key}' = w.workflow_key
                ORDER BY v.practice_id
                """))
                .containsExactly(
                        "911:5:921:states-how-to-verify-the-change:states-how-to-verify-the-change:1:t:t",
                        "917:2:981:avoids-unsafe-panics-and-chosen-crashes:avoids-unsafe-panics-and-chosen-crashes:1:t:t");
        assertThat(column(db, "SELECT count(*) FROM practice_version WHERE id < 920"))
                .containsExactly("2");
        assertThat(column(db, """
                SELECT concat_ws(':', v.number, q.compared_version_id, q.channel, q.test_state, a.changed_keys)
                FROM practice_version_use u
                JOIN practice_version v ON v.id = u.practice_version_id
                JOIN practice_version_publication q ON q.practice_version_id = v.id
                JOIN config_audit_event a ON a.workspace_id = v.workspace_id AND a.entity_id = v.practice_id::text
                WHERE a.actor_kind = 'SYSTEM' AND a.entity_type = 'PRACTICE_DEFINITION'
                    AND u.id = (SELECT max(id) FROM practice_version_use WHERE practice_id = 911)
                """))
                .containsExactly("5:921:UPGRADE:NOT_NEEDED:{versionId,reviewDigest,catalogBaseDigest}");
        assertThat(column(db, "SELECT id || ':' || state FROM practice ORDER BY id"))
                .containsExactly(
                        "911:ACTIVE",
                        "912:STOPPED",
                        "913:ACTIVE",
                        "914:DRAFT",
                        "915:STOPPED",
                        "916:STOPPED",
                        "917:ACTIVE");
        assertThat(column(db, instanceBases))
                .as("the copies still have the scripts of the instance admin as their bases")
                .isEqualTo(before);
        assertThat(column(db, """
                SELECT a.entity_id FROM config_audit_event a JOIN practice p ON p.id::text = a.entity_id
                WHERE a.workspace_id = p.workspace_id AND a.actor_kind = 'SYSTEM' AND a.entity_type = 'PRACTICE_DEFINITION'
                    AND a.changed_keys = ARRAY['state'] AND p.stopped_at IS NOT NULL
                ORDER BY a.entity_id
                """)).containsExactly("912", "915", "916");
        assertThat(column(db, """
                SELECT slug || ':' || coalesce(definition#>>'{definition,script}', '-') || ':'
                    || coalesce(definition#>>'{workflow,key}', '-') || ':' || (base#>>'{workflow,key}')
                FROM catalog_entry WHERE base->'definition'->'script' = 'null'::jsonb ORDER BY slug COLLATE "C"
                """))
                .containsExactly(
                        "avoids-unsafe-panics-and-chosen-crashes:return 7;:-:avoids-unsafe-panics-and-chosen-crashes",
                        "states-how-to-verify-the-change:-:states-how-to-verify-the-change:states-how-to-verify-the-change");
        assertThatThrownBy(() -> execute(db, "UPDATE practice_version SET number = 99 WHERE id = 921"))
                .rootCause()
                .hasMessageContaining("practice versions are immutable");

        var done = column(db, STATE);
        execute(db, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        migrate(db);
        assertThat(column(db, STATE)).containsExactlyInAnyOrderElementsOf(done);
    }

    @Test
    void shouldLeaveNothingBehindWhenItsLastStatementFails() throws Exception {
        var db = TestDatabaseCleanup.createDatabase("script_conversion_failed");
        PracticeMigrationFixture.upgradeBefore(db, "prod", FLOOR);
        execute(db, ROWS);
        PracticeMigrationFixture.upgradeBefore(migrationRole(db), "prod", CHANGELOG);
        execute(db, """
                CREATE FUNCTION refuse_last_statement() RETURNS trigger LANGUAGE plpgsql AS
                    $$ BEGIN RAISE EXCEPTION 'refused in the test'; END $$;
                CREATE TRIGGER refuse_last_statement BEFORE UPDATE ON catalog_entry
                    FOR EACH ROW EXECUTE FUNCTION refuse_last_statement();
                """);
        var state = column(db, STATE);
        var objects = column(db, OBJECTS);

        assertThatThrownBy(() -> migrate(db))
                .isInstanceOf(LiquibaseException.class)
                .hasMessageContaining("refused in the test");

        assertThat(column(db, STATE)).containsExactlyInAnyOrderElementsOf(state);
        assertThat(column(db, OBJECTS)).containsExactlyInAnyOrderElementsOf(objects);
    }

    /**
     * The migration stores the packages of the engine before the runtime, and the catalog offers their successors.
     * {@code conversion.test.ts} in {@code runtime/src/converter} converts each of these packages to its successor.
     * The change to the runtime then gives each copy the successor: {@link StoredWorkMigrationTest}.
     */
    @Test
    void shouldLeaveACopyOfEachShippedPracticeAsAFreshCopyWithItsStoredPackage() throws Exception {
        var db = TestDatabaseCleanup.createDatabase("script_conversion_shipped");
        PracticeMigrationFixture.upgradeBefore(db, "prod", CHANGELOG);
        var json = JsonMapper.builder().build();
        var offers = json.createObjectNode();
        var stored = ShippedPractices.workflows();
        for (var offer : ShippedCatalogFixture.LOADER.catalog().practices()) {
            ObjectNode document = json.valueToTree(offer.definition());
            // The converted release has no file extensions in a practice.
            ((ObjectNode) document.path("definition").path("reads")).remove("extensions");
            // Its schema requires this key. The change to the runtime removes it.
            ((ObjectNode) document.path("definition")).putNull("scan");
            if (offer.definition().workflow() != null)
                ((ObjectNode) document.path("workflow")).set("files", json.valueToTree(stored.get(offer.slug())));
            offers.set(offer.slug(), document);
        }
        execute(db, WORKSPACES + """
                CREATE TABLE offer AS SELECT * FROM jsonb_each($doc$%s$doc$::jsonb) WITH ORDINALITY AS o(slug, doc, id);
                WITH pinned AS (
                    SELECT id, slug, jsonb_set(doc - 'workflow', '{definition,reads,contract}', '"3.0.0"') AS doc
                    FROM offer
                )
                INSERT INTO practice(id, workspace_id, slug, kind, current_version_id, state, catalog_slug, catalog_base)
                SELECT id, 901, slug, doc->>'kind', 1000 + id, 'ACTIVE', slug,
                    jsonb_set(doc, '{definition,script}', '"export default {};"') FROM pinned;
                INSERT INTO practice_version(id, workspace_id, practice_id, number, definition, meaning_key)
                SELECT 1000 + id, workspace_id, id, 1, catalog_base->'definition', 1000 + id FROM practice;
                """.formatted(json.writeValueAsString(offers)));

        migrate(db);
        PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(db), "prod", "-feat-runtime.xml");

        assertThat(column(db, """
                SELECT o.slug FROM offer o
                JOIN practice p ON p.id = o.id
                JOIN practice_version v ON v.workspace_id = p.workspace_id AND v.id = p.current_version_id
                LEFT JOIN workflow_version w ON w.workspace_id = v.workspace_id AND w.id = v.workflow_version_id
                WHERE p.state <> 'ACTIVE' OR p.catalog_base <> o.doc OR v.definition <> o.doc->'definition'
                    OR w.files IS DISTINCT FROM o.doc#>'{workflow,files}'
                    OR v.workflow_practice_key IS DISTINCT FROM o.doc#>>'{workflow,practiceKey}'
                """)).isEmpty();
        assertThat(column(db, "SELECT 1 FROM workflow_version")).isNotEmpty();
    }

    /** The migration role also runs every other change set after 1.0.0-rc.31 over this history. */
    @Test
    void shouldKeepEarlierResultsWithTheirVersionAndComparableWithLaterOnes() throws Exception {
        var db = PracticeMigrationFixture.historyBefore("prod", FLOOR);
        PracticeMigrationFixture.upgradeBefore(migrationRole(db), "prod", CHANGELOG);
        execute(db, """
                SET session_replication_role = replica;
                UPDATE practice_version SET definition = jsonb_set(definition, '{script}', '"return 1;"'),
                    workflow_version_id = NULL, workflow_practice_key = NULL WHERE id = 992131;
                UPDATE practice p SET current_version_id = v.id, catalog_slug = 'states-how-to-verify-the-change',
                    catalog_base = jsonb_build_object('kind', p.kind, 'groupSlug', null, 'definition', v.definition)
                FROM practice_version v WHERE v.id = 992131 AND p.workspace_id = v.workspace_id AND p.id = v.practice_id;
                """);
        String records = """
                SELECT 'review' || to_jsonb(r)::text FROM review r
                UNION ALL SELECT 'result' || to_jsonb(r)::text FROM review_check r
                UNION ALL SELECT 'version' || to_jsonb(v)::text FROM practice_version v
                """;
        var before = column(db, records);

        migrate(db);

        assertThat(column(db, records)).containsAll(before);
        assertThat(column(db, """
                SELECT DISTINCT concat_ws(':', later.workflow_version_id IS NOT NULL, later.meaning_key = earlier.meaning_key)
                FROM review_check r
                JOIN practice_version earlier ON earlier.workspace_id = r.workspace_id AND earlier.id = r.practice_version_id
                JOIN practice p ON p.workspace_id = r.workspace_id AND p.id = r.practice_id
                JOIN practice_version later ON later.workspace_id = p.workspace_id AND later.id = p.current_version_id
                JOIN practice_version_publication q ON q.practice_version_id = later.id AND q.compared_version_id = earlier.id
                """)).containsExactly("t:t");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(db), "prod");
    }

    @Test
    void shouldStopBeforeTheFirstPendingChangeAndNameADamagedPractice(CapturedOutput output) throws Exception {
        var db = TestDatabaseCleanup.createDatabase("script_conversion_damaged");
        PracticeMigrationFixture.upgradeBefore(db, "prod", FLOOR);
        execute(db, ROWS + "UPDATE practice_version SET definition = definition - 'reads' WHERE id = 931;");
        var before = column(db, "SELECT id FROM databasechangelog ORDER BY orderexecuted");
        var owner = migrationRole(db);

        assertThatThrownBy(() -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG))
                .isInstanceOf(LiquibaseException.class)
                .hasMessageContaining("the stored text of a practice is damaged");

        assertThat(output.getAll())
                .contains("The stored text of the practice", "Private name", "in workspace 902 is damaged.")
                .doesNotContain("in workspace 901", "Private prompt");
        assertThat(column(db, "SELECT id FROM databasechangelog ORDER BY orderexecuted"))
                .isEqualTo(before);
    }

    /** The login that the chart migrates with. Only the test rows need the container's superuser. */
    private static TestDatabase migrationRole(TestDatabase db) {
        PostgreSQLTestContainer.applyDatabaseRoles(
                db.jdbcUrl().substring(db.jdbcUrl().lastIndexOf('/') + 1));
        return PostgreSQLTestContainer.asOwner(db);
    }

    private static void migrate(TestDatabase db) throws Exception {
        var owner = migrationRole(db);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            // The next request on this connection must not act for a workspace of the conversion.
            try (var statement = connection.createStatement();
                    var bound = statement.executeQuery("SELECT current_owner_workspace()")) {
                assertThat(bound.next()).isTrue();
                assertThat(bound.getObject(1)).isNull();
            }
        }
    }
}
