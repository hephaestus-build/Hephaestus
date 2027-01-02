package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.util.ClassUtils;

/**
 * PostgreSQL plans every SQL statement of the application against the finished schema, as the role of the application:
 * a table, a column, an operator or a right that is missing fails here, also when no other test runs the statement.
 */
@Tag("database")
class SqlAgainstSchemaDatabaseTest {
    private static final TestDatabase MIGRATED = PostgreSQLTestContainer.createMigratedDatabase("sql_against_schema");

    /**
     * PostgreSQL needs the type of a parameter here, for example in {@code ? IS NULL} or {@code unnest(?)}. The driver
     * sends one that the text does not show. The report names these statements.
     */
    private static final Set<String> UNTYPED = Set.of("42P18", "42P08", "42725", "42804");

    /** Quoted text, comments and casts hold no parameter. */
    private static final Pattern PARAMETER = Pattern.compile("""
            '(?:[^']|'')*'|"(?:[^"]|"")*"|--[^\\n]*|/\\*.*?\\*/|\\$(\\w*)\\$.*?\\$\\1\\$|::\
            |(?<spel>[:?]\\#\\{(?:[^{}]|\\{[^{}]*})*})|(?<name>:[A-Za-z_]\\w*)|(?<operator>\\?\\?)|(?<place>\\?\\d*)""", Pattern.DOTALL);

    private static final Pattern LIST = Pattern.compile("\\bIN\\s*$", Pattern.CASE_INSENSITIVE);

    /** The migration runs these as the owner of the schema. */
    private static final Set<String> OF_THE_OWNER =
            Set.of("de.tum.cit.aet.hephaestus.platform.persistence.RowSweepAdmissionKey.install");

    private record Sql(String name, String text, Map<String, String> types) {}

    private record Refusal(String state, String name, String message, String sql, boolean untyped) {}

    @Test
    void shouldPlanEveryStatementOfTheApplication() throws Exception {
        var found = SqlTexts.in(JavaSources.parse(sources()));
        var statements = new ArrayList<Sql>(annotated());
        int annotations = statements.size();
        for (var statement : found.statements())
            for (String text : statement.texts()) statements.add(new Sql(statement.name(), text, Map.of()));
        assertThat(annotations).isPositive();
        assertThat(statements).hasSizeGreaterThan(annotations);
        var refusals = new ArrayList<Refusal>();
        NativeOrganization.seed(MIGRATED);
        NativeOrganization.workspaces(MIGRATED, 978001);
        try (Connection application = connect(PostgreSQLTestContainer.asApplication(MIGRATED));
                Connection owner = connect(PostgreSQLTestContainer.asOwner(MIGRATED))) {
            for (Sql sql : statements) plan(OF_THE_OWNER.contains(sql.name()) ? owner : application, sql, refusals);
        }
        var report = new ArrayList<String>();
        report.add("annotations\t" + annotations);
        report.add("written\t" + (statements.size() - annotations));
        found.statements().stream()
                .filter(statement -> statement.texts().isEmpty())
                .forEach(statement -> report.add("run time\t" + statement.name() + "\t"
                        + statement.source().replaceAll("\\s+", " ")));
        found.passedOn().forEach(call -> report.add("passed on\t" + call.replaceAll("\\s+", " ")));
        found.unread().forEach(constant -> report.add("unread\t" + constant));
        refusals.forEach(refusal -> report.add(refusal.state() + "\t" + refusal.name() + "\t" + refusal.message() + "\t"
                + refusal.sql().replaceAll("\\s+", " ")));
        Path folder = Files.createDirectories(Path.of("build/test-results/databaseTest/schema"));
        Files.write(folder.resolve("sql.tsv"), report);

        assertThat(refusals.stream()
                        .filter(refusal -> !(refusal.untyped() && UNTYPED.contains(refusal.state())))
                        .map(refusal -> refusal.state() + " " + refusal.name() + ": " + refusal.message()))
                .isEmpty();
    }

    private static List<Path> sources() throws IOException {
        var sources = new ArrayList<Path>();
        for (Path root : PRODUCTION_SOURCES)
            try (var paths = Files.walk(root)) {
                paths.filter(path -> path.toString().endsWith(".java")).forEach(sources::add);
            }
        return sources;
    }

    /** An import of every class does not fit in the heap of a database test, so this reads the repositories alone. */
    private static List<Sql> annotated() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                return definition.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(Repository.class));
        var statements = new ArrayList<Sql>();
        for (var candidate : scanner.findCandidateComponents("de.tum.cit.aet.hephaestus")) {
            Class<?> type = ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null);
            if (!Application.class
                    .getProtectionDomain()
                    .getCodeSource()
                    .getLocation()
                    .equals(type.getProtectionDomain().getCodeSource().getLocation())) continue;
            for (Method method : type.getDeclaredMethods()) {
                var query = AnnotatedElementUtils.findMergedAnnotation(method, Query.class);
                if (query == null || !query.nativeQuery()) continue;
                for (String text : List.of(query.value(), query.countQuery()))
                    if (!text.isEmpty())
                        statements.add(
                                new Sql("annotation " + type.getName() + "." + method.getName(), text, types(method)));
            }
        }
        return statements;
    }

    /** The types that the driver sends. It leaves the type of a time to the server. */
    private static Map<String, String> types(Method method) {
        var types = new HashMap<String, String>();
        int position = 0;
        for (var parameter : method.getParameters()) {
            position++;
            String type = type(parameter.getParameterizedType());
            if (type == null) continue;
            var named = parameter.getAnnotation(Param.class);
            types.put(":" + (named == null ? parameter.getName() : named.value()), type);
            types.put("?" + position, type);
        }
        return types;
    }

    private static @Nullable String type(Type type) {
        if (type instanceof ParameterizedType many
                && many.getRawType() instanceof Class<?> raw
                && Collection.class.isAssignableFrom(raw)) return type(many.getActualTypeArguments()[0]);
        if (type == Long.class || type == long.class) return "bigint";
        if (type == Integer.class || type == int.class) return "integer";
        if (type == Boolean.class || type == boolean.class) return "boolean";
        if (type == String.class) return "varchar";
        if (type == UUID.class) return "uuid";
        return null;
    }

    private static Connection connect(TestDatabase role) throws SQLException {
        var database = NativeOrganization.inWorkspace(NativeOrganization.bind(role), 978001);
        var settings = new Properties();
        settings.setProperty("user", database.username());
        settings.setProperty("password", database.password());
        // The extended protocol would read $1 as a parameter of its own.
        settings.setProperty("preferQueryMode", "simple");
        Connection connection = DriverManager.getConnection(database.jdbcUrl(), settings);
        try (var statement = connection.createStatement()) {
            statement.execute("SET plan_cache_mode = force_generic_plan");
        }
        return connection;
    }

    private static void plan(Connection connection, Sql sql, List<Refusal> refusals) throws SQLException {
        // Spring and Hibernate send a named parameter once for each place, so each place has its own type.
        var types = new ArrayList<String>();
        var text = new StringBuilder();
        String read = sql.text().replace("\\:", ":");
        Matcher parts = PARAMETER.matcher(read);
        int places = 0;
        while (parts.find()) {
            String parameter = null;
            if (parts.group("spel") != null) parameter = parts.group("spel");
            else if (parts.group("name") != null) parameter = parts.group("name");
            else if (parts.group("place") != null)
                parameter = parts.group("place").equals("?") ? "?" + ++places : parts.group("place");
            String replacement = parts.group();
            if (parts.group("operator") != null) replacement = "?";
            else if (parameter != null) {
                types.add(sql.types().getOrDefault(parameter, "unknown"));
                replacement = "$" + types.size();
                // Hibernate adds the parentheses of a list.
                if (LIST.matcher(read.substring(0, parts.start())).find()) replacement = "(" + replacement + ")";
            }
            parts.appendReplacement(text, Matcher.quoteReplacement(replacement));
        }
        parts.appendTail(text);
        String declared = types.isEmpty() ? "" : "(" + String.join(",", types) + ")";
        String values = types.isEmpty() ? "" : "(" + String.join(",", Collections.nCopies(types.size(), "NULL")) + ")";
        try (var statement = connection.createStatement()) {
            statement.execute("DEALLOCATE ALL");
            statement.execute("PREPARE one" + declared + " AS " + text);
            // PREPARE checks names and types. Only the start of the plan checks the rights of the role.
            statement.execute("EXPLAIN EXECUTE one" + values);
        } catch (SQLException refused) {
            refusals.add(new Refusal(
                    String.valueOf(refused.getSQLState()),
                    sql.name(),
                    String.valueOf(refused.getMessage()).replaceAll("\\s+", " "),
                    sql.text(),
                    types.contains("unknown")));
        }
    }
}
