package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A foreign key follows a module edge in one direction: the module of the referencing table declares the module of the
 * referenced table, and that module does not declare it back (ADR 0138). Two modules that declare each other have no
 * lower module, so a key between them stays listed until the cycle closes. A reference against the edge is a plain id
 * with no foreign key, and the higher module writes both rows through the lower module's port. Every table has an owner
 * module, so a table without an entity is registered in {@link TableOwners#NATIVE_TABLES}. An undeclared edge that
 * touches a mentoring module has no exception. Main's earlier keys against an edge are listed one by one in
 * {@code legacy-foreign-keys.txt}. Keys that first crossed a boundary when a module split out are in
 * {@code split-foreign-keys.txt}.
 */
@Tag("database")
class ForeignKeyDirectionDatabaseTest {
    private static final String FOREIGN_KEYS = """
            SELECT c.conname, src.relname, dst.relname FROM pg_constraint c
            JOIN pg_class src ON src.oid = c.conrelid JOIN pg_class dst ON dst.oid = c.confrelid
            WHERE c.contype = 'f' AND c.connamespace = 'public'::regnamespace AND NOT src.relispartition
            ORDER BY c.conname
            """;

    private static final String TABLES = """
            SELECT c.relname FROM pg_class c WHERE c.relnamespace = 'public'::regnamespace
              AND c.relkind IN ('r', 'p') AND NOT c.relispartition
              AND c.relname NOT IN ('databasechangelog', 'databasechangeloglock')
            ORDER BY 1
            """;

    private static final String FUNCTIONS = """
            SELECT p.proname, coalesce(p.prosrc, '') || ' ' || coalesce(pg_get_function_sqlbody(p.oid), '')
            FROM pg_proc p WHERE p.pronamespace = 'public'::regnamespace AND p.prokind IN ('f', 'p')
              AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass AND d.objid = p.oid
                AND d.deptype = 'e')
            ORDER BY 1
            """;

    private static final String TRIGGERS = """
            SELECT c.relname, p.proname FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
            JOIN pg_proc p ON p.oid = t.tgfoid
            WHERE NOT t.tgisinternal AND c.relnamespace = 'public'::regnamespace AND NOT c.relispartition
            ORDER BY 1, 2
            """;

    private static final TestDatabase MIGRATED =
            PostgreSQLTestContainer.createMigratedDatabase("foreign_key_direction");

    /** The part of {@link ModuleBordersArchTest} that only the finished schema shows. */
    @Test
    void shouldAddNoUseAcrossABorderInAFunctionATriggerOrAForeignKey() throws SQLException, IOException {
        var applicationModules = ModulithVerificationTest.applicationModules();
        // The import of HephaestusArchitectureTest beside this one does not fit in the heap of a database test JVM.
        var production = applicationModules.stream()
                .flatMap(module -> module.getBasePackage().stream())
                .toList();
        var schema = TableUses.Schema.of(applicationModules, production);
        var bodies = new TreeMap<String, String>();
        var triggers = new TreeMap<String, Set<String>>();
        var keys = new HashSet<Borders.Use>();
        try (var connection =
                        DriverManager.getConnection(MIGRATED.jdbcUrl(), MIGRATED.username(), MIGRATED.password());
                var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery(FUNCTIONS)) {
                // Two functions can share a name with other parameters.
                while (rows.next()) bodies.merge(rows.getString(1), rows.getString(2), (one, two) -> one + "; " + two);
            }
            try (var rows = statement.executeQuery(TRIGGERS)) {
                while (rows.next())
                    triggers.computeIfAbsent(rows.getString(1), table -> new TreeSet<>())
                            .add(rows.getString(2));
            }
            try (var rows = statement.executeQuery(FOREIGN_KEYS)) {
                while (rows.next()) keys.add(new Borders.Use(rows.getString(2), rows.getString(3)));
            }
        }
        assertThat(TableUses.written(bodies.getOrDefault(TableUses.SHARED_ERASURE, ""), schema))
                .as(
                        "%s writes the tables of TableUses.SHARED_ERASURE_WRITES. Add a new table there. If one is missing"
                                + " here, a migration lost it, or removed it on purpose: then remove its name",
                        TableUses.SHARED_ERASURE)
                .containsExactlyInAnyOrderElementsOf(TableUses.SHARED_ERASURE_WRITES);
        var uses = new TreeMap<String, Set<Borders.Use>>(
                TableUses.inFunctions(triggers, bodies, TableUses.statements(production), schema));
        uses.put(TableUses.KEY, keys);
        assertThat(uses.values()).as("The schema has functions and keys").noneMatch(Set::isEmpty);
        var modules = TargetModules.read();
        Borders.assertListed(modules, uses.keySet(), TableUses.refused(uses, modules, schema));
    }

    @Test
    void shouldGiveEveryTableAnOwnerAndPointEveryForeignKeyAlongAModuleEdge() throws SQLException {
        var owners = TableOwners.byTable(ModulithVerificationTest.applicationModules());
        var keys = keys(MIGRATED, owners, ModulithVerificationTest.declaredDependencies());
        assertThat(keys.refused())
                .as("Register an owner for each table, and store a reference against a mentoring edge as a plain id")
                .isEmpty();
        LegacyBoundaryBaseline.assertMatches(
                List.of("legacy-foreign-keys", "split-foreign-keys"), keys.crossing(), List.of());
    }

    @Test
    void shouldRefuseAForeignKeyFromPracticesToMentoringAndATableWithoutAnOwner() throws SQLException {
        var database = PostgreSQLTestContainer.createDatabase("foreign_key_direction_fixture");
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE thread (id bigint PRIMARY KEY);
                    CREATE TABLE review (id bigint PRIMARY KEY);
                    CREATE TABLE result (id bigint PRIMARY KEY, thread_id bigint CONSTRAINT sfk_result_thread_id
                        REFERENCES thread (id));
                    CREATE TABLE inbox_item (id bigint PRIMARY KEY, result_id bigint CONSTRAINT sfk_inbox_item_result_id
                        REFERENCES result (id));
                    CREATE TABLE native_inbox (id bigint PRIMARY KEY, review_id bigint CONSTRAINT sfk_native_inbox_review
                        REFERENCES review (id));
                    CREATE TABLE agent_run (id bigint PRIMARY KEY, review_id bigint CONSTRAINT sfk_agent_run_review
                        REFERENCES review (id));
                    CREATE TABLE turn (id bigint PRIMARY KEY, run_id bigint CONSTRAINT sfk_turn_run
                        REFERENCES agent_run (id));
                    CREATE TABLE account (id bigint PRIMARY KEY, review_id bigint CONSTRAINT sfk_account_review
                        REFERENCES review (id));
                    CREATE TABLE auth_event (id bigint PRIMARY KEY, account_id bigint CONSTRAINT sfk_auth_event_account
                        REFERENCES account (id));
                    """);
        }
        var owners = Map.of(
                "thread",
                "mentor",
                "result",
                "practices",
                "inbox_item",
                "mentor",
                "review",
                "practices",
                "agent_run",
                "agent",
                "account",
                "accounts",
                "auth_event",
                "core",
                "turn",
                "mentor");
        // The Mentor and the agent module declare each other, so the key of a turn has no lower module.
        var declared = Map.of(
                "mentor",
                List.of("practices::spi", "agent"),
                "practices",
                List.of("core"),
                "agent",
                List.of("core", "mentor::turns"));
        var keys = keys(database, owners, declared);
        assertThat(keys.refused())
                .containsExactlyInAnyOrder(
                        "sfk_result_thread_id: result (practices) -> thread (mentor)",
                        "native_inbox: a table without an owner module");
        assertThat(keys.crossing())
                .containsExactly(
                        "sfk_account_review: account (accounts) -> review (practices)",
                        "sfk_agent_run_review: agent_run (agent) -> review (practices)",
                        "sfk_auth_event_account: auth_event (core) -> account (accounts)",
                        "sfk_turn_run: turn (mentor) -> agent_run (agent)");
    }

    private record Keys(List<String> refused, List<String> crossing) {}

    private static Keys keys(TestDatabase database, Map<String, String> owners, Map<String, List<String>> declared)
            throws SQLException {
        var refused = new ArrayList<String>();
        var crossing = new ArrayList<String>();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var statement = connection.createStatement()) {
            try (var tables = statement.executeQuery(TABLES)) {
                while (tables.next()) {
                    if (!owners.containsKey(tables.getString(1)))
                        refused.add(tables.getString(1) + ": a table without an owner module");
                }
            }
            try (var keys = statement.executeQuery(FOREIGN_KEYS)) {
                while (keys.next()) {
                    String source = owners.get(keys.getString(2));
                    String target = owners.get(keys.getString(3));
                    if (source == null || target == null || source.equals(target)) continue;
                    boolean declaredEdge = declares(declared, source, target);
                    if (declaredEdge && !declares(declared, target, source)) continue;
                    String key = "%s: %s (%s) -> %s (%s)"
                            .formatted(keys.getString(1), keys.getString(2), source, keys.getString(3), target);
                    if (!declaredEdge && MentoringModules.touches(source, target)) refused.add(key);
                    else crossing.add(key);
                }
            }
        }
        return new Keys(refused, crossing);
    }

    private static boolean declares(Map<String, List<String>> declared, String source, String target) {
        return declared.getOrDefault(source, List.of()).stream()
                .map(ModulithVerificationTest::moduleOf)
                .anyMatch(target::equals);
    }
}
