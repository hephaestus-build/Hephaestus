package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A table that no production code writes is a dead store. Its readers return nothing, its erasure and its tenancy rule
 * guard nothing, and each one is schema and code to delete or a writer that never landed. A table counts as written
 * when production code creates one of its entities, or when production SQL or a changelog inserts into it, as a
 * trigger does. {@code dead-stores.txt} lists the mapped entities for which the rule finds no writer.
 */
class DeadStoreArchTest extends HephaestusArchitectureTest {
    private static final Pattern INSERT = Pattern.compile(
            "(?i)\\binsert\\s+into\\s+(?:public\\.)?(?<table>\"?[a-z_][a-z0-9_]*\"?(?:\\.\"?[a-z_][a-z0-9_]*)?)");

    private static final Path CHANGELOGS = Path.of("src/main/resources/db");

    @Test
    void shouldWriteEveryMappedTableInProduction() throws IOException {
        var inserted = new TreeSet<String>();
        for (Path root : PRODUCTION_SOURCES) {
            for (Path file : files(root, ".java")) {
                for (String sql : SourceSql.statements(Files.readString(file))) inserted.addAll(insertedTables(sql));
            }
        }
        for (Path file : files(CHANGELOGS, ".xml", ".sql")) {
            String migration = Files.readString(file).replaceAll("(?s)<!--.*?-->", "");
            inserted.addAll(insertedTables(migration));
        }
        // A change set that the starting schema replaced (ADR 0195) filled this queue, and an installation can still
        // have
        // open rows. Operators queue rows again with docs/admin/correct-commit-links.mdx. The table goes with #7708.
        inserted.add("commit_identity_resolution");
        // Only an earlier release wrote the withdrawals and restorations of feedback. The rows stay (ADR 0121):
        // they keep withdrawn feedback hidden, and staff and the person's export still read them.
        inserted.add("feedback_decision");
        // Earlier releases wrote check-ins. A data access request reads them. Forget goal and erasure delete them.
        inserted.add("mentor_check_in");
        // Earlier releases wrote the jobs and the steps of a review. Exports, erasures and the pages of old reviews
        // read
        // them until the tables go.
        inserted.add("review_job");
        inserted.add("review_step");
        LegacyBoundaryBaseline.assertMatches(
                "dead-stores",
                deadStores(classes, inserted, HephaestusArchitectureTest::inProduction, Entity.class),
                "A mapped table that no production code writes. Write it where the feature needs it, or delete the"
                        + " entity, its readers and its table, and remove its line");
    }

    @Test
    void shouldFindATableThatNobodyWrites() {
        JavaClasses fixtures = new ClassFileImporter()
                .importClasses(Dead.class, Created.class, Built.class, Inserted.class, Writer.class);
        assertThat(deadStores(
                        fixtures,
                        insertedTables("INSERT INTO \"inserted\" VALUES (1)"),
                        type -> true,
                        FixtureEntity.class))
                .containsExactly(Dead.class.getName());
        assertThat(insertedTables("INSERT INTO public.\"mentor_event\" (id) VALUES (1)"))
                .containsExactly("mentor_event");
        assertThat(insertedTables("INSERT INTO gitlab.issue (id) VALUES (1)"))
                .as("a tool's table is not the table of the same name in another schema")
                .containsExactly("gitlab.issue");
    }

    static List<String> deadStores(
            JavaClasses types,
            Set<String> inserted,
            Predicate<JavaClass> counted,
            Class<? extends Annotation> entityAnnotation) {
        var tables = new TreeMap<String, List<JavaClass>>();
        for (JavaClass type : types) {
            if (counted.test(type) && type.isAnnotatedWith(entityAnnotation))
                tables.computeIfAbsent(table(type), name -> new ArrayList<>()).add(type);
        }
        var dead = new TreeSet<String>();
        for (Map.Entry<String, List<JavaClass>> table : tables.entrySet()) {
            if (inserted.contains(table.getKey())) continue;
            if (table.getValue().stream().noneMatch(entity -> created(entity, counted)))
                table.getValue().forEach(entity -> dead.add(entity.getName()));
        }
        return List.copyOf(dead);
    }

    /** Whether code outside the entity constructs it, or calls a static factory or builder that it declares. */
    private static boolean created(JavaClass entity, Predicate<JavaClass> counted) {
        var accesses = new ArrayList<JavaAccess<?>>();
        accesses.addAll(entity.getConstructorCallsToSelf());
        accesses.addAll(entity.getConstructorReferencesToSelf());
        for (JavaMethodCall call : entity.getMethodCallsToSelf()) {
            if (call.getTarget()
                    .resolveMember()
                    .filter(DeadStoreArchTest::isFactory)
                    .isPresent()) accesses.add(call);
        }
        return accesses.stream()
                .map(JavaAccess::getOriginOwner)
                .anyMatch(origin -> counted.test(origin) && !within(origin, entity));
    }

    private static boolean isFactory(JavaMethod method) {
        JavaClass returned = method.getRawReturnType();
        return method.getModifiers().contains(JavaModifier.STATIC) && within(returned, method.getOwner());
    }

    private static boolean within(JavaClass type, JavaClass outer) {
        for (JavaClass current = type; ; current = current.getEnclosingClass().orElseThrow()) {
            if (current.equals(outer)) return true;
            if (current.getEnclosingClass().isEmpty()) return false;
        }
    }

    /** The table of an entity: its {@code @Table} name, its entity superclass's table, or its snake-case name. */
    private static String table(JavaClass entity) {
        if (entity.isAnnotatedWith(Table.class)) {
            String name = entity.getAnnotationOfType(Table.class).name();
            if (!name.isEmpty()) return TableOwners.table(entity);
        }
        var parent = entity.getRawSuperclass().filter(type -> type.isAnnotatedWith(Entity.class));
        if (parent.isPresent()) return table(parent.get());
        return TableOwners.table(entity);
    }

    static Set<String> insertedTables(String text) {
        var tables = new TreeSet<String>();
        Matcher insert = INSERT.matcher(text);
        while (insert.find()) tables.add(insert.group("table").replace("\"", "").toLowerCase(Locale.ROOT));
        return tables;
    }

    private static List<Path> files(Path root, String... suffixes) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(path -> Stream.of(suffixes).anyMatch(path.toString()::endsWith))
                    .sorted()
                    .toList();
        }
    }

    /** Stands in for {@code @Entity}: an entity in the test tree would join the persistence unit of every context. */
    @Retention(RetentionPolicy.RUNTIME)
    private @interface FixtureEntity {}

    @FixtureEntity
    private static final class Dead {}

    @FixtureEntity
    private static final class Created {}

    @FixtureEntity
    private static final class Built {
        static Built of() {
            return new Built();
        }
    }

    @FixtureEntity
    @Table(name = "\"inserted\"")
    private static final class Inserted {}

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Writer {
        Created create() {
            return new Created();
        }

        Built build() {
            return Built.of();
        }
    }
}
