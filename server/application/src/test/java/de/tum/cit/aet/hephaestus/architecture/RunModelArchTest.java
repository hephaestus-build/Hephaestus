package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.NativeQuery;

/**
 * A table that holds a lease expiry is a lease model: its own claim,
 * expiry, retry and recovery. The runtime runs work and keeps its own state. The outbox ({@code agent_action}) runs effects, and
 * {@code provider_event} runs intake. Any other lease model is listed in {@code run-models.txt}.
 */
class RunModelArchTest extends HephaestusArchitectureTest {
    private static final Set<String> RUN_MODELS = Set.of("agent_action", "provider_event");

    /** {@code UPDATE t SET ... leased_until = ...}: the statement that takes or extends a lease. */
    private static final Pattern LEASES = Pattern.compile(
            "(?is)\\bupdate\\s+(?:only\\s+)?(?:public\\.)?(?<table>[a-z_][a-z0-9_]*)\\b(?:\\s+(?:as\\s+)?[a-z_][a-z0-9_]*)?"
                    + "\\s+set\\b(?<assignments>.*?)(?=\\b(?:where|returning|from)\\b|;|$)");

    private static final Pattern EXPIRY = Pattern.compile("(?i)\\b(?:leased_until|lease_expires_at|locked_until)\\s*=");

    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    @Test
    void shouldRunWorkOnlyOnTheSharedRunModels() throws IOException {
        var tables = new TreeSet<String>(leasedTables(annotationSql(classes)));
        tables.addAll(leasedTables(sourceSql()));
        tables.removeAll(RUN_MODELS);
        LegacyBoundaryBaseline.assertMatches(
                "run-models",
                tables,
                "A table with its own lease beside the outbox and provider_event. Run the work on the"
                        + " runtime instead, and remove the line of a lease you deleted");
    }

    @Test
    void shouldFindALeaseButNotAReadOfOne() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(Leases.class);
        assertThat(leasedTables(annotationSql(fixtures))).containsExactly("mentor_attempt");
        assertThat(
                        leasedTables(
                                List.of(
                                        "update provider_event r set state = 'QUEUED' from conversation j where r.leased_until <= now()")))
                .isEmpty();
    }

    static Set<String> leasedTables(List<String> statements) {
        var tables = new TreeSet<String>();
        for (String sql : statements) {
            Matcher update = LEASES.matcher(sql);
            while (update.find()) {
                if (EXPIRY.matcher(update.group("assignments")).find())
                    tables.add(update.group("table").toLowerCase(Locale.ROOT));
            }
        }
        return tables;
    }

    private static List<String> annotationSql(JavaClasses types) {
        var sql = new ArrayList<String>();
        for (JavaClass type : types) {
            for (JavaMethod method : type.getMethods()) sql.addAll(SourceSql.annotationSql(method, false));
        }
        return sql;
    }

    /** SQL in string literals and text blocks outside query annotations, such as a JdbcTemplate statement. */
    private static List<String> sourceSql() throws IOException {
        var statements = new ArrayList<String>();
        try (var files = Files.walk(PRODUCTION_SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                statements.addAll(SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(file))));
            }
        }
        return statements;
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    interface Leases {
        @NativeQuery("UPDATE mentor_attempt SET state = 'LEASED', leased_until = :until WHERE id = :id")
        int lease(long id, Instant until);

        @NativeQuery("UPDATE mentor_attempt SET state = 'DONE' WHERE leased_until > :now")
        int end(Instant now);
    }
}
