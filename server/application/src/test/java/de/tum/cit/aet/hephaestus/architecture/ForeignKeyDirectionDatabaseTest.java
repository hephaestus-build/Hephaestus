package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A new foreign key points to a table of the same module or a lower one, in the order of {@link ServerParts}. A
 * tenancy key identifies the organization or workspace of the row and does not permit access to its table. Every table has an owner module, so a table without an
 * entity is registered in {@link TableOwners#NATIVE_TABLES}.
 */
@Tag("database")
class ForeignKeyDirectionDatabaseTest {
    private static final String FOREIGN_KEYS =
            """
            SELECT""" + OwnSchemas.name("src") + """
            ,""" + OwnSchemas.name("dst") + """
            , ARRAY(
                SELECT quote_ident(s.attname) || '=' || quote_ident(d.attname)
                FROM unnest(c.conkey, c.confkey) WITH ORDINALITY AS pair(src_col, dst_col, position)
                JOIN pg_attribute s ON s.attrelid=c.conrelid AND s.attnum=pair.src_col
                JOIN pg_attribute d ON d.attrelid=c.confrelid AND d.attnum=pair.dst_col
                ORDER BY pair.position)
            FROM pg_constraint c
            JOIN pg_class src ON src.oid = c.conrelid JOIN pg_class dst ON dst.oid = c.confrelid
            WHERE c.contype = 'f' AND c.connamespace IN""" + OwnSchemas.OIDS + """
            AND NOT src.relispartition
            ORDER BY c.conname
            """;

    private static final String TABLES = """
            SELECT""" + OwnSchemas.name("c") + """
            FROM pg_class c WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
              AND c.relkind IN ('r', 'p') AND NOT c.relispartition
              AND c.relname NOT IN ('databasechangelog', 'databasechangeloglock')
            ORDER BY 1
            """;

    private static final String FUNCTIONS = """
            SELECT p.proname, coalesce(p.prosrc, '') || ' ' || coalesce(pg_get_function_sqlbody(p.oid), ''),
                   NOT p.prosecdef AND p.proowner = 'hephaestus_owner'::regrole
                   AND p.proconfig @> ARRAY['search_path=pg_catalog, pg_temp']
                   AND NOT has_function_privilege('hephaestus_app', p.oid, 'EXECUTE')
            FROM pg_proc p WHERE p.pronamespace IN""" + OwnSchemas.OIDS + """
            AND p.prokind IN ('f', 'p')
              AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass AND d.objid = p.oid
                AND d.deptype = 'e')
            ORDER BY 1
            """;

    private static final String TRIGGERS = """
            SELECT""" + OwnSchemas.name("c") + """
            , p.proname FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
            JOIN pg_proc p ON p.oid = t.tgfoid
            WHERE NOT t.tgisinternal AND c.relnamespace IN""" + OwnSchemas.OIDS + """
            AND NOT c.relispartition
            ORDER BY 1, 2
            """;

    private static final TestDatabase MIGRATED =
            PostgreSQLTestContainer.createMigratedDatabase("foreign_key_direction");

    /** The part of {@link ServerPartsArchTest} that only the finished schema shows. */
    @Test
    void shouldAddNoUseAcrossABorderInAFunctionATriggerOrAForeignKey() throws SQLException, IOException {
        var applicationModules = ModulithVerificationTest.applicationModules();
        // The import of HephaestusArchitectureTest beside this one does not fit in the heap of a database test JVM.
        var production = applicationModules.stream()
                .flatMap(module -> module.getBasePackage().stream())
                .toList();
        var schema = TableUses.Schema.of(applicationModules, production);
        var bodies = new TreeMap<String, String>();
        var privateFunctions = new HashSet<String>();
        var triggers = new TreeMap<String, Set<String>>();
        var keys = new HashSet<ServerParts.Use>();
        try (var connection =
                        DriverManager.getConnection(MIGRATED.jdbcUrl(), MIGRATED.username(), MIGRATED.password());
                var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery(FUNCTIONS)) {
                // Two functions can share a name with other parameters.
                while (rows.next()) {
                    String name = rows.getString(1);
                    if (rows.getBoolean(3) && !bodies.containsKey(name)) privateFunctions.add(name);
                    else privateFunctions.remove(name);
                    bodies.merge(name, rows.getString(2), (one, two) -> one + "; " + two);
                }
            }
            try (var rows = statement.executeQuery(TRIGGERS)) {
                while (rows.next())
                    triggers.computeIfAbsent(rows.getString(1), table -> new TreeSet<>())
                            .add(rows.getString(2));
            }
            keys.addAll(moduleKeys(statement));
        }
        var modules = ServerParts.read();
        var uses = new TreeMap<String, Set<ServerParts.Use>>(TableUses.inFunctions(
                triggers, bodies, TableUses.statements(production), TableUses.CONTRACTS, modules, schema));
        uses.put(TableUses.KEY, keys);
        var erasure = TableUses.erasure(bodies, TableUses.CONTRACTS, modules, schema);
        // One violation must not hide the others.
        SoftAssertions.assertSoftly(all -> {
            all.assertThat(TableUses.acrossModules(bodies, triggers, modules, schema))
                    .as("A function uses tables of one module. A trigger uses only tables of the module that fires it")
                    .isEmpty();
            all.assertThat(privateFunctions)
                    .as("The admission check is private")
                    .contains("sweep_admitted");
            all.assertThat(erasure.violations())
                    .as("Only a guarded entry point calls an erasure step. Each step uses only its module's tables")
                    .isEmpty();
            all.assertThat(erasure.steps())
                    .as(
                            "Each step runs as the invoker with a pinned path, belongs to the owner and denies the application EXECUTE")
                    .isSubsetOf(privateFunctions);
            all.check(() -> everyChildOfAnOrganizationHasAnErasureDecision(erasure.organizationWrites()));
            all.assertThat(TableUses.wrongContracts(TableUses.CONTRACTS, bodies, modules, schema))
                    .as(
                            "A contract uses only its own tables. Its helpers use no table, call no other project function and run no dynamic SQL.")
                    .isEmpty();
            all.assertThat(uses.values())
                    .as("The schema has functions and keys")
                    .noneMatch(Set::isEmpty);
            all.assertThat(TableUses.outsideItsTool(TableUses.KEY, keys))
                    .as("Tools can name public tables. Only a host can also reference its Git repositories and commits")
                    .isEmpty();
            all.assertThat(TableUses.acrossPlatform(uses, modules, schema))
                    .as("The platform uses no table of a module, and only the platform writes its own")
                    .isEmpty();
            all.check(() -> LegacyBoundaryBaseline.assertMatches(
                    "server-database", TableUses.violations(TableUses.refused(uses, modules, schema))));
        });
    }

    /** Compare both ordered column lists. A second key on the same pair of tables can still cross a border. */
    private static Set<ServerParts.Use> moduleKeys(Statement statement) throws SQLException {
        var keys = new HashSet<ServerParts.Use>();
        try (var rows = statement.executeQuery(FOREIGN_KEYS)) {
            while (rows.next()) {
                String target = rows.getString(2);
                var columns = List.of((String[]) rows.getArray(3).getArray());
                boolean tenancy = switch (target) {
                    case "organization" -> columns.equals(List.of("organization_id=id"));
                    case "workspace" ->
                        columns.equals(List.of("workspace_id=id"))
                                || columns.equals(List.of("organization_id=organization_id", "workspace_id=id"));
                    default -> false;
                };
                if (!tenancy) keys.add(new ServerParts.Use(rows.getString(1), target));
            }
        }
        return keys;
    }

    @Test
    void shouldRecognizeOnlyTheKeysThatIdentifyTheTenant() throws SQLException {
        var database = PostgreSQLTestContainer.createDatabase("tenancy_key_fixture");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE organization (id bigint PRIMARY KEY, code bigint UNIQUE);
                    CREATE TABLE workspace (id bigint PRIMARY KEY, organization_id bigint, UNIQUE (organization_id, id));
                    CREATE TABLE history (
                        organization_id bigint REFERENCES organization(id),
                        workspace_id bigint REFERENCES workspace(id),
                        FOREIGN KEY (organization_id, workspace_id) REFERENCES workspace(organization_id, id));
                    """);
            assertThat(moduleKeys(statement)).isEmpty();
            statement.execute("""
                    ALTER TABLE history ADD COLUMN other_workspace_id bigint REFERENCES workspace(id);
                    ALTER TABLE history ADD FOREIGN KEY (organization_id) REFERENCES organization(code);
                    CREATE TABLE wrong_pair (organization_id bigint, owner_id bigint,
                        FOREIGN KEY (organization_id, owner_id) REFERENCES workspace(organization_id, id));
                    """);
            assertThat(moduleKeys(statement))
                    .containsExactlyInAnyOrder(
                            new ServerParts.Use("history", "organization"),
                            new ServerParts.Use("history", "workspace"),
                            new ServerParts.Use("wrong_pair", "workspace"));
        }
    }

    @Test
    void shouldGiveEveryTableAnOwner() throws SQLException {
        assertThat(withoutOwner(MIGRATED, TableOwners.byTable(ModulithVerificationTest.applicationModules())))
                .as("Register the owner of each table without an entity in TableOwners.NATIVE_TABLES")
                .isEmpty();
    }

    @Test
    void shouldFindATableWithoutAnOwner() throws SQLException {
        var database = PostgreSQLTestContainer.createDatabase("foreign_key_direction_fixture");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE review (id bigint PRIMARY KEY);
                    CREATE TABLE native_inbox (id bigint) PARTITION BY RANGE (id);
                    CREATE TABLE native_inbox_first PARTITION OF native_inbox FOR VALUES FROM (0) TO (9);
                    """);
        }
        assertThat(withoutOwner(database, Map.of("review", "reviews"))).containsExactly("native_inbox");
    }

    /** A new foreign key must not hide a new store of customer data behind a cascade. */
    private void everyChildOfAnOrganizationHasAnErasureDecision(Set<String> organizationWrites)
            throws SQLException, IOException {
        var owned = new TreeSet<String>();
        try (var connection =
                        DriverManager.getConnection(MIGRATED.jdbcUrl(), MIGRATED.username(), MIGRATED.password());
                var statement = connection.createStatement();
                var rows = statement.executeQuery("""
                WITH RECURSIVE children(id) AS (
                    SELECT 'public.organization'::regclass::oid
                    UNION
                    SELECT c.conrelid FROM pg_constraint c JOIN children p ON p.id=c.confrelid
                    WHERE c.contype='f'
                )
                SELECT""" + OwnSchemas.name("child") + """
                FROM children JOIN pg_class child ON child.oid=children.id
                WHERE NOT child.relispartition AND child.relnamespace IN""" + OwnSchemas.OIDS)) {
            while (rows.next()) owned.add(rows.getString(1));
        }
        owned.removeAll(organizationWrites);
        try (var stream =
                Objects.requireNonNull(getClass().getResourceAsStream("/architecture/organization-erasure.txt"))) {
            var decisions = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .toList();
            assertThat(owned)
                    .as("Tables purged earlier or removed with their parent")
                    .containsExactlyInAnyOrderElementsOf(decisions);
        }
    }

    private static List<String> withoutOwner(TestDatabase database, Map<String, String> owners) throws SQLException {
        var without = new ArrayList<String>();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement();
                var tables = statement.executeQuery(TABLES)) {
            while (tables.next()) if (!owners.containsKey(tables.getString(1))) without.add(tables.getString(1));
        }
        return without;
    }
}
