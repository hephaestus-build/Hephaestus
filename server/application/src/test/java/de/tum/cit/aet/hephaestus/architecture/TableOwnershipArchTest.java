package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.RELEASED_MIGRATIONS;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.core.database.SystemSecretSealingChange;
import de.tum.cit.aet.hephaestus.core.privacy.RestrictionAliasBackfillChange;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import liquibase.change.custom.CustomChange;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A module reads only its own tables, and another module's through that module's interface (ADR 0138). The test reads
 * every SQL string in the production source, whichever API runs it, and the compiled value of each query
 * annotation, its count query included. The tables of a module are the tables of its entities, its join
 * tables, and the tables without an entity that {@link TableOwners#NATIVE_TABLES} assigns. Main's
 * earlier reads are listed in {@code legacy-native-table-reads.txt}. Reads that first crossed a boundary when accounts
 * and operations split out are in {@code split-native-table-reads.txt}. The ten-owner move (ADR 0188) exposed the reads in
 * {@code moved-table-reads.txt}. Only that list may hold a read that touches a mentoring module, and no change can
 * extend it. JPQL names entities instead of tables, and the compiler does not see them in a string, so those reads have
 * their own list, {@code moved-jpql-reads.txt}.
 */
class TableOwnershipArchTest extends HephaestusArchitectureTest {
    /**
     * Named exceptions for split reads only: a migration class and each table that it may read. Released Java
     * migrations must operate on the whole schema as it stood at that point in time. They keep their old packages, and
     * the moves gave these tables to Accounts and to the platform. Every other read stays in a baseline. Each class must
     * stay a {@code CustomChange} that reads each table listed for it.
     */
    private static final Map<String, Set<String>> SPLIT_MIGRATION_READS = Map.of(
            RestrictionAliasBackfillChange.class.getName(), Set.of("identity_restriction"),
            SystemSecretSealingChange.class.getName(), Set.of("jwt_signing_key", "login_provider", "system_secret"));

    private static final Pattern KEYWORD =
            Pattern.compile("\\b(?:from|join|into|update|using|table)\\s+", Pattern.CASE_INSENSITIVE);
    private static final String NAME = "(?:\"?[a-z_][a-z0-9_]*\"?\\s*\\.\\s*)?\"?([a-z_][a-z0-9_]*)\"?";
    /** One table of a list, schema-qualified and quoted or not, with its alias and the comma before the next. */
    private static final Pattern LISTED_TABLE = Pattern.compile(
            "\\s*(?:only\\s+)?" + NAME
                    + "(?:\\s+(?:as\\s+)?(?!on\\b|where\\b|set\\b|using\\b)[a-z_][a-z0-9_]*)?(\\s*,)?",
            Pattern.CASE_INSENSITIVE);

    @Test
    void shouldReadNoTableOfAnotherModuleInSql() throws IOException {
        var modules = ModulithVerificationTest.applicationModules();
        var owners = TableOwners.byTable(modules);
        // A query annotation built from constants is whole only in the compiled class.
        Map<String, List<String>> compiled = new TreeMap<>();
        var migrations = new HashSet<String>();
        for (var module : modules) {
            for (JavaClass type : module.getBasePackage().stream().toList()) {
                compiled.computeIfAbsent(type.getName().replaceAll("\\$.*", ""), outer -> new ArrayList<>())
                        .addAll(annotationSql(type));
            }
        }
        for (String migration : SPLIT_MIGRATION_READS.keySet()) {
            if (classes.get(migration).isAssignableTo(CustomChange.class)) migrations.add(migration);
        }
        var reads = new ArrayList<Read>();
        for (Path root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                for (Path source :
                        paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String type =
                            root.relativize(source).toString().replace('/', '.').replace(".java", "");
                    String module = modules.getModuleByType(type)
                            .map(found -> found.getIdentifier().toString())
                            .orElseGet(() -> releasedMigrations(type));
                    if (module == null) continue;
                    var inSource = SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(source)));
                    reads.addAll(reads(module, type, sites(inSource, compiled.getOrDefault(type, List.of())), owners));
                }
            }
        }
        assertThat(migrations).as("Each named class is a Java migration").isEqualTo(SPLIT_MIGRATION_READS.keySet());
        Map<String, Set<String>> exempted = new TreeMap<>();
        var crossing = new ArrayList<Read>();
        for (Read read : reads) {
            if (SPLIT_MIGRATION_READS.getOrDefault(read.type(), Set.of()).contains(read.table()))
                exempted.computeIfAbsent(read.type(), type -> new HashSet<>()).add(read.table());
            else crossing.add(read);
        }
        assertThat(exempted)
                .as("Each named migration reads each table listed for it")
                .isEqualTo(SPLIT_MIGRATION_READS);
        LegacyBoundaryBaseline.assertMatches(
                List.of("legacy-native-table-reads", "split-native-table-reads", "moved-table-reads"),
                counted(crossing),
                counted(crossing.stream().filter(Read::touchesMentoring).toList()));
    }

    /** A path such as {@code c.workspace.slug} follows a mapped association, which the entity boundary already lists. */
    @Test
    void shouldReadNoEntityOfAnotherModuleInJpql() throws IOException {
        var modules = ModulithVerificationTest.applicationModules();
        var owners = TableOwners.byEntity(modules);
        Map<String, List<String>> compiled = new TreeMap<>();
        for (var module : modules) {
            for (JavaClass type : module.getBasePackage().stream().toList())
                compiled.computeIfAbsent(type.getName().replaceAll("\\$.*", ""), outer -> new ArrayList<>())
                        .addAll(annotationJpql(type));
        }
        var reads = new ArrayList<Read>();
        for (Path root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                for (Path source :
                        paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String type =
                            root.relativize(source).toString().replace('/', '.').replace(".java", "");
                    var module = modules.getModuleByType(type);
                    if (module.isEmpty()) continue;
                    var inSource = SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(source)));
                    reads.addAll(entityReads(
                            module.get().getIdentifier().toString(),
                            type,
                            sites(inSource, compiled.getOrDefault(type, List.of())),
                            owners));
                }
            }
        }
        LegacyBoundaryBaseline.assertMatches("moved-jpql-reads", counted(reads));
    }

    /** The old top package of a released migration, which no module holds, or null. */
    private static @Nullable String releasedMigrations(String type) {
        return RELEASED_MIGRATIONS.stream()
                .filter(top -> type.startsWith(BASE_PACKAGE + "." + top + "."))
                .findFirst()
                .orElse(null);
    }

    private record Read(String module, String type, String table, String owner) {
        boolean touchesMentoring() {
            return MentoringModules.touches(module, owner);
        }

        String key() {
            return module + " " + type + " reads " + table + " of " + owner;
        }
    }

    @Test
    void shouldFindAReadOfAnotherModulesTableInEveryFormOfSql() {
        var owners =
                Map.of("relationship", "relationship", "conversation_entry", "conversation", "result", "practices");
        String source = """
            class Fixture {
                @Query(value = "SELECT * FROM relationship WHERE id IN (SELECT 1)", // an open ( in a comment
                       nativeQuery = true)
                List<Long> annotated();
                // jdbc.update("DELETE FROM conversation_entry"): a comment runs no SQL.
                String escaped = \"""
                        ends only here: \\\""" Use @Query(
                        \""";
                String hint = "Use @Query(";
                void later() { jdbc.query("SELECT '--' AS separator, x.* FROM relationship x"); }
                void jdbc() { jdbc.update("DELETE FROM /* rows of a person */ " + "conversation_entry WHERE id = ?", 1); }
                String block = \"""
                        SELECT 1 FROM result r, relationship x -- a comment
                        JOIN conversation_entry e ON true
                        \""";
                // Prose that names a table from relationship is no SQL.
            }
            """;
        assertThat(counted(reads(
                        "practices",
                        "Fixture",
                        SourceSql.statements(SourceSql.withoutQueryAnnotations(source)),
                        owners)))
                .as("the annotation is read from the compiled class, not from the source")
                .containsExactly(
                        "practices Fixture reads conversation_entry of conversation x2",
                        "practices Fixture reads relationship of relationship x2");
        var compiled = annotationSql(classesWithTests.get(ConstantQueries.class));
        assertThat(counted(reads("practices", "ConstantQueries", compiled, owners)))
                .as("constant-assembled SQL with a comment, a quoted count query, and two annotations with one text")
                .containsExactly(
                        "practices ConstantQueries reads conversation_entry of conversation x2",
                        "practices ConstantQueries reads relationship of relationship x5");
    }

    @Test
    void shouldFindAnEntityOfAnotherModuleInEveryFormOfJpql() {
        var owners = Map.of("Review", "reviews", "Result", "reviews", "Feedback", "mentor");
        var compiled = annotationJpql(classesWithTests.get(EntityQueries.class));
        assertThat(compiled).as("a native query is not JPQL").hasSize(4);
        assertThat(counted(entityReads("mentor", "EntityQueries", compiled, owners)))
                .as(
                        "a list, a join on a condition, a subquery, a bulk change and a count query; never a path or a table")
                .containsExactly(
                        "mentor EntityQueries reads Result of reviews x3",
                        "mentor EntityQueries reads Review of reviews x3");
        assertThat(counted(entityReads(
                        "mentor",
                        "Fixture",
                        SourceSql.statements("entities.createQuery(\"SELECT r FROM \" + \"Review r\", Review.class)"),
                        owners)))
                .as("a query that an entity manager creates")
                .containsExactly("mentor Fixture reads Review of reviews x1");
    }

    @Test
    void shouldCountEachCompiledAnnotationAndEachOtherSiteOnItsOwn() {
        String sql = "SELECT * FROM conversation_entry WHERE id = 1";
        var owners = Map.of("conversation_entry", "conversation");
        assertThat(counted(reads("practices", "T", sites(List.of(sql), List.of(sql, sql)), owners)))
                .as("a JDBC literal and two annotations with the same text are three sites")
                .containsExactly("practices T reads conversation_entry of conversation x3");
    }

    @Test
    void shouldLetAMentoringModuleRunSqlOnlyThroughAQueryAnnotation() {
        var fixtures = DescribedPredicate.<JavaClass>describe(
                "SQL entry fixtures", type -> type.getName().startsWith(TableOwnershipArchTest.class.getName() + "$"));
        assertThat(checkedSqlOnly(fixtures)
                        .evaluate(classesWithTests)
                        .getFailureReport()
                        .getDetails())
                .anySatisfy(detail -> assertThat(detail).contains("RunsJdbcSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsNamedSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsClientSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsTypedNativeQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("RefersToNativeQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsPlainJdbc"))
                .noneSatisfy(detail -> assertThat(detail).contains("QueriesThroughARepository"))
                .noneSatisfy(detail -> assertThat(detail).contains("ConstantQueries"));
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentoring-direct-sql",
                checkedSqlOnly(MentoringModules.CODE),
                classes,
                "Use a repository query annotation so the table ownership check can read the complete statement");
    }

    /** A call of, or a method reference to, an entity manager's native query, whichever overload. */
    private static final ArchCondition<JavaClass> CREATE_NATIVE_QUERY =
            new ArchCondition<>("create a native query of an entity manager") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    for (JavaCodeUnitAccess<?> access : type.getCodeUnitAccessesFromSelf()) {
                        if (access.getTargetOwner().isAssignableTo(EntityManager.class)
                                && access.getName().equals("createNativeQuery"))
                            // noClasses() inverts the condition: each access that meets it is a violation.
                            events.add(SimpleConditionEvent.satisfied(type, access.getDescription()));
                    }
                }
            };

    /**
     * A mentoring module runs SQL only in query annotations, whose values this test reads whole. SQL that a
     * {@code JdbcTemplate} or an entity manager runs could be assembled at run time.
     */
    static ArchRule checkedSqlOnly(DescribedPredicate<JavaClass> subjects) {
        return checkedSqlOnly(subjects, assignableTo(Connection.class).or(assignableTo(Statement.class)));
    }

    static ArchRule checkedSqlOnly(
            DescribedPredicate<JavaClass> subjects, DescribedPredicate<JavaClass> directJdbcTypes) {
        return noClasses()
                .that(subjects)
                .should()
                .dependOnClassesThat()
                .areAssignableTo(JdbcOperations.class)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(NamedParameterJdbcOperations.class)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(JdbcClient.class)
                .orShould()
                .dependOnClassesThat(directJdbcTypes)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(DataSource.class)
                .orShould(CREATE_NATIVE_QUERY)
                .because("a query annotation is SQL that the table ownership test can read whole");
    }

    /** The SQL sites of one class: the source statements outside query annotations, and each compiled annotation. */
    private static List<String> sites(List<String> inSource, List<String> compiled) {
        var sites = new ArrayList<>(inSource);
        compiled.stream().map(SourceSql::normalized).forEach(sites::add);
        return sites;
    }

    /** Each read and how often it occurs. */
    private static List<String> counted(List<Read> reads) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Read read : reads) counts.merge(read.key(), 1, Integer::sum);
        return counts.entrySet().stream()
                .map(entry -> entry.getKey() + " x" + entry.getValue())
                .toList();
    }

    private static List<String> annotationJpql(JavaClass type) {
        return type.getMethods().stream()
                .filter(method -> method.isAnnotatedWith(Query.class)
                        && !method.getAnnotationOfType(Query.class).nativeQuery())
                .flatMap(method -> SourceSql.annotationSql(method, false).stream())
                .toList();
    }

    private static List<String> annotationSql(JavaClass type) {
        return type.getMethods().stream()
                .flatMap(method -> SourceSql.annotationSql(method, true).stream())
                .toList();
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface QueriesThroughARepository extends Repository<Object, Long> {
        @Query(value = "SELECT 1", nativeQuery = true)
        int one();
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface EntityQueries extends Repository<Object, Long> {
        @Query(
                "SELECT f FROM Feedback f, Review r JOIN Result s ON s.id = f.resultId JOIN f.review v WHERE v.id = r.id")
        List<Object> joined();

        @Query("UPDATE Feedback f SET f.state = 'READY' WHERE EXISTS (SELECT 1 FROM Result r WHERE r.id = f.resultId)")
        void change();

        @Query(
                value = "SELECT f FROM Feedback f JOIN FETCH f.review",
                countQuery = "SELECT count(r) FROM Review r JOIN Result s ON s.review = r JOIN Review o ON o.id = s.id")
        List<Object> page();

        @Query(value = "SELECT * FROM Review", nativeQuery = true)
        List<Object> sql();
    }

    private static final String TABLE = "relationship";

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface ConstantQueries extends Repository<Object, Long> {
        @Query(value = "SELECT * FROM /* rows */ " + TABLE, nativeQuery = true)
        List<Long> rows();

        @Query(
                value = "SELECT * FROM result r",
                countQuery = "SELECT count(*) FROM \"public\".\"" + TABLE + "\" x",
                nativeQuery = true)
        List<Long> page();

        @Query(value = "SELECT * FROM conversation_entry", nativeQuery = true)
        List<Long> entries();

        @Query(value = "SELECT * FROM conversation_entry", nativeQuery = true)
        List<Long> sameEntries();

        @Query(
                value = "SELECT '--' AS separator, r.* FROM relationship r WHERE r.note <> 'FROM conversation_entry'",
                nativeQuery = true)
        List<Long> separated();

        @Query(value = "SELECT $$--$$ AS separator, r.* FROM public . relationship r", nativeQuery = true)
        List<Long> dollarQuoted();

        @Query(value = "SELECT 1 AS \"revision$tag$\" FROM relationship", nativeQuery = true)
        List<Long> dollarInAnIdentifier();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsNamedSql {
        int one(NamedParameterJdbcTemplate jdbc) {
            Integer one = jdbc.queryForObject("SELECT 1", Map.of(), Integer.class);
            return one == null ? 0 : one;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsClientSql {
        Object one(JdbcClient jdbc) {
            return jdbc.sql("SELECT 1").query().singleValue();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsTypedNativeQuery {
        Object one(EntityManager entities) {
            return entities.createNativeQuery("SELECT 1", Long.class).getSingleResult();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RefersToNativeQuery {
        Function<String, jakarta.persistence.Query> query(EntityManager entities) {
            return entities::createNativeQuery;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsPlainJdbc {
        boolean run(Connection connection, String table) throws SQLException {
            try (var statement = connection.createStatement()) {
                return statement.execute("SELECT * FROM " + table);
            }
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsJdbcSql {
        int one(JdbcTemplate jdbc) {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            return one == null ? 0 : one;
        }
    }

    /** The reads of other modules' tables in one source file, from its string literals and text blocks. */
    private static List<Read> reads(String module, String type, List<String> statements, Map<String, String> owners) {
        return reads(module, type, statements, owners, table -> table.toLowerCase(Locale.ROOT));
    }

    /** An entity name is case-sensitive, which tells it apart from a table, a path and prose. */
    private static List<Read> entityReads(
            String module, String type, List<String> statements, Map<String, String> owners) {
        return reads(module, type, statements, owners, UnaryOperator.identity());
    }

    private static List<Read> reads(
            String module,
            String type,
            List<String> statements,
            Map<String, String> owners,
            UnaryOperator<String> name) {
        var violations = new ArrayList<Read>();
        for (String sql : statements) {
            Matcher keywords = KEYWORD.matcher(sql);
            Matcher listed = LISTED_TABLE.matcher(sql);
            while (keywords.find()) {
                int from = keywords.end();
                boolean more = true;
                while (more && listed.region(from, sql.length()).lookingAt()) {
                    String table = name.apply(listed.group(1));
                    String owner = owners.get(table);
                    if (owner != null && !owner.equals(module)) violations.add(new Read(module, type, table, owner));
                    more = listed.group(2) != null;
                    from = listed.end();
                }
            }
        }
        return violations;
    }
}
