package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.repository.Repository;

class NativeIdProviderBindingArchTest extends HephaestusArchitectureTest {

    private static final Path JAVA = Path.of("src/main/java");
    private static final Path CHANGELOG = Path.of("src/main/resources/db/changelog");
    private static final Path BASELINE = Path.of("src/test/resources/native-id-provider-binding-baseline.txt");
    private static final String ID = "(?:[a-z0-9_]*(?:native_id|nativeid)|provider_user_key|provideruserkey|subject)";
    private static final Pattern NATIVE_ID = Pattern.compile(
            "native_id|nativeid|provider_user_key|provideruserkey|\\bsubject\\b", Pattern.CASE_INSENSITIVE);
    private static final String NAME = "[a-z_][a-z0-9_]*";
    private static final String PATH = "(?:" + NAME + "\\.)*";
    private static final String PROVIDER =
            "(?:(?:source_)?provider_id|providerid|provider\\.id|(?:source_)?connection_id|connectionid|connection\\.id)";
    private static final String EQUALITY = "\\s*(?:=(?!=)|\\bin\\b)\\s*";
    private static final Pattern SQL_BLOCK = Pattern.compile("<sql(?:\\s[^>]*?)?>(.*?)</sql>", Pattern.DOTALL);
    private static final Pattern FUNCTION_BODY =
            Pattern.compile("(?i)\\bas\\s+(\\$(?:[a-z_]\\w*)?\\$)(.*?)\\1", Pattern.DOTALL);
    private static final Pattern TOKEN = Pattern.compile(
            "'(?:[^']|'')*'|[();]|\\b(?:select|where|on|having|and|or|not|union|intersect|except|returning|set|"
                    + "order|group|values)\\b|(?<![:.$\\w])(?:(?<native>" + PATH + ID + ")"
                    + "(?<operation>" + EQUALITY + ")(?<other>(?:cast\\(\\s*)?" + PATH + ID + "\\b)?"
                    + "|(?<provider>" + PATH + PROVIDER + ")" + EQUALITY
                    + "(?<value>[:?$a-z_0-9][a-z0-9_.$]*|'')"
                    + "|(?<identity>" + PATH + "provider_?(?<part>type|origin))\\s*=\\s*"
                    + "(?<same>" + PATH + "provider_?\\k<part>)(?![\\w.$]))");
    private static final Pattern DERIVED =
            Pattern.compile("(?:find|read|get|query|search|stream|count|exists|delete|remove)\\w*?By(.+)");
    private static final Pattern DERIVED_ID =
            Pattern.compile("(?:^|[._A-Z])[A-Za-z_]*(?:NativeId|ProviderUserKey)(?:In|Is|Equals)?$");
    private static final Pattern DERIVED_PROVIDER =
            Pattern.compile("(?:Provider_?Id|(?:Source)?Connection_?Id)(?:In|Is|Equals)?");
    private static final Pattern OR = Pattern.compile("Or(?=[A-Z])");
    private static final Pattern AND = Pattern.compile("And(?=[A-Z])");
    private static final Set<String> QUERY_ANNOTATIONS = Set.of("Query", "NativeQuery");

    // This predicate binds the repository provider to the monitor workspace's source connection.
    // The view of Connections, workspace_source_provider, names that provider. Pin its shape so weakening the shared
    // predicate cannot weaken this test's check.
    private static final String MONITOR_SCOPE = normalized(MonitoredRepositoryScope.NATIVE_RTM_R);
    private static final boolean REVIEWED_MONITOR_SCOPE =
            fingerprint(MONITOR_SCOPE).equals("af20976c0e464639192e8cdcf8c826e332fde5aad9d793306fbba84fd0f324d1");

    // Until the monitor gained a connection column, the workspace alone selected the source.
    // Keep the original pin for migrations against that schema. Current queries must bind both keys.
    private static final String WORKSPACE_MONITOR_SCOPE =
            MONITOR_SCOPE.replace(" and monitor_source.connection_id = rtm.connection_id", "");
    private static final boolean REVIEWED_WORKSPACE_MONITOR_SCOPE = fingerprint(WORKSPACE_MONITOR_SCOPE)
            .equals("fd72d5a711244f787abbd4ba1362462dc02877280640bfc7d478aa9d2663a526");

    // The removal predicate uses the same keys, including on an ended connection.
    private static final String RETAINED_SCOPE = normalized(MonitoredRepositoryScope.RETAINED_RTM_R);
    private static final boolean REVIEWED_RETAINED_SCOPE =
            fingerprint(RETAINED_SCOPE).equals("3eeea333328b90fe20464e736b4ddc8d6e56c112c4785cdc73b2c87082d09590");

    // The one predicate that compares a copied identity's subject binds its provider by type and origin, which
    // identity_provider holds unique together. It reads them from JSON keys, which the normalization blanks, so the
    // rule for type and origin cannot see them. Pin its text so a change to it needs a review of this test.
    private static final String COPIED_IDENTITY = normalized(CopiedIdentityMatch.PERSON);
    private static final boolean REVIEWED_COPIED_IDENTITY = fingerprint(CopiedIdentityMatch.PERSON)
            .equals("db29d77dff2751abdf8f70804e13c02c6605966663916fe3fb478f779feb24e3");

    // A person's choice counts at each address of their Outline team, so this predicate binds the team, or the server
    // where there is no team, and never one provider. Pin its text so a change to it needs a review of this test.
    private static final String OUTLINE_PERSON_GUARD = normalized(OutlineDocumentRepository.PERSON_PROJECTION_GUARD);
    private static final boolean REVIEWED_OUTLINE_PERSON_GUARD = fingerprint(OUTLINE_PERSON_GUARD)
            .equals("b1b0b8b44e2c24c44ae2c79c2e4a0539d81d450ec9e2821e6dff6c6ed436c395");

    private record Violation(Path file, long line, String predicate, String statement) {

        @Override
        public String toString() {
            return file + ":" + line + " " + predicate;
        }

        String key() {
            return file + " | " + predicate + " | " + fingerprint(statement);
        }
    }

    @Test
    void shouldBindProviderNativeIdsInDeclaredQueries() throws IOException {
        List<Violation> violations = new ArrayList<>();
        scanQueryMethods(violations);
        scanJava(violations);
        try (var files = Files.walk(CHANGELOG)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                if (file.toString().endsWith(".xml")) {
                    String source = Files.readString(file);
                    var blocks = SQL_BLOCK.matcher(source);
                    while (blocks.find()) {
                        String sql = blocks.group(1).replace("<![CDATA[", "").replace("]]>", "");
                        scanMigration(
                                file,
                                source.substring(0, blocks.start(1)).lines().count(),
                                sql,
                                violations);
                    }
                } else if (file.toString().endsWith(".sql")) {
                    scanMigration(file, 1, Files.readString(file), violations);
                }
            }
        }
        assertThat(violations.stream().map(Violation::key))
                .as("Bind the provider or connection in the same predicate. Call sites: %s", violations)
                .containsExactlyInAnyOrderElementsOf(Files.readAllLines(BASELINE).stream()
                        .filter(line -> !line.isBlank() && !line.startsWith("#"))
                        .toList());
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "SELECT r FROM Repo r WHERE r.nativeId = :id AND r.provider.id = :p | 0",
                "SELECT r FROM Repo r WHERE r.nativeId IN :ids AND r.provider.id = :p | 0",
                "SELECT id FROM item WHERE source_provider_id = :p AND source_native_id = :id | 0",
                "SELECT id FROM item WHERE target_provider_id = :p AND source_native_id = :id | 1",
                "SELECT r FROM Repo r WHERE r.nativeId = :id AND s.provider.id = :p | 1",
                "SELECT r FROM Repo r WHERE r.nativeId = :id OR r.provider.id = :p | 1",
                "SELECT r FROM Repo r WHERE r.nativeId = :id AND NOT r.provider.id = :p | 1",
                "SELECT r FROM Repo r WHERE r.nativeId = :id AND r.provider.id = r.provider.id | 1",
                "SELECT r FROM Repo r WHERE r.nativeId = :id AND EXISTS (SELECT 1 FROM Repo r WHERE r.provider.id = :p) | 1",
                "SELECT r FROM Repo r WHERE r.provider.id = :p AND (r.nativeId = :first OR r.nativeId = :second) | 0"
            },
            delimiter = '|')
    void shouldRequireProviderBindingForTheMatchedRelation(String query, int expected) {
        List<Violation> violations = new ArrayList<>();
        scan(Path.of("fixture"), 1, query, violations);
        assertThat(violations).hasSize(expected);
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "k.\"providerType\"=i.\"providerType\" AND k.\"providerOrigin\"=i.\"providerOrigin\" AND k.subject=i.subject | 0",
                "i.subject = k.subject AND k.provider_type = i.provider_type AND i.provider_origin = k.provider_origin | 0",
                "k.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND k.provider_type=i.provider_type AND k.subject=i.subject | 1",
                "k.provider_origin=i.provider_origin AND k.subject=i.subject OR k.provider_type=i.provider_type | 1",
                "k.provider_type=i.provider_type AND k.subject=i.subject OR k.provider_origin=i.provider_origin | 1",
                "(k.provider_type=i.provider_type OR k.open) AND k.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND (k.provider_origin=i.provider_origin OR k.open) AND k.subject=i.subject | 1",
                "k.provider_type=o.provider_type AND k.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND k.provider_origin=o.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=k.provider_type AND k.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND i.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_origin AND k.provider_origin=i.provider_type AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND NOT k.provider_origin=i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=i.provider_type AND k.provider_origin<>i.provider_origin AND k.subject=i.subject | 1",
                "k.provider_type=k.provider_type AND k.provider_origin=k.provider_origin AND k.subject=k.subject | 1",
                "k.provider_type=i.provider_type AND k.provider_origin=i.provider_origin AND k.subject=:subject | 1"
            },
            delimiter = '|')
    void shouldAcceptProviderTypeAndOriginOnlyTogetherBetweenTheSameRelations(String condition, int expected) {
        List<Violation> violations = new ArrayList<>();
        scan(Path.of("fixture"), 1, "SELECT 1 FROM copied k JOIN requested i ON " + condition, violations);
        assertThat(violations).hasSize(expected);
    }

    @Test
    void shouldRecognizeTheSharedMonitorScopeOnlyWithItsProviderBinding() {
        List<Violation> violations = new ArrayList<>();
        String query = "SELECT r.id FROM repository r JOIN repository_to_monitor rtm ON "
                + MonitoredRepositoryScope.NATIVE_RTM_R;
        scan(Path.of("fixture"), 1, query, violations);
        assertThat(violations).isEmpty();

        String retained = query.replace(MonitoredRepositoryScope.NATIVE_RTM_R, MonitoredRepositoryScope.RETAINED_RTM_R);
        scan(Path.of("fixture"), 1, retained, violations);
        assertThat(violations).isEmpty();
        scan(Path.of("fixture"), 1, query.replace("monitor_source.provider_id = r.provider_id", "TRUE"), violations);
        scan(
                Path.of("fixture"),
                1,
                retained.replace("monitor_source.connection_id = rtm.connection_id", "TRUE"),
                violations);
        assertThat(violations).hasSize(2);
    }

    @Test
    void shouldRequireTheMonitorConnectionAsSoonAsTheSchemaStoresIt() {
        var before = CHANGELOG.resolve("next/20261224131400-fixture.xml");
        var after = CHANGELOG.resolve("next/20261229225700-fixture.xml");
        String query = "SELECT r.id FROM repository r JOIN repository_to_monitor rtm ON " + WORKSPACE_MONITOR_SCOPE;
        List<Violation> violations = new ArrayList<>();
        scanMigration(before, 1, query, violations);
        assertThat(violations).isEmpty();

        scanMigration(before, 1, query.replace("monitor_source.provider_id = r.provider_id", "true"), violations);
        scanMigration(after, 1, query, violations);
        scan(JAVA.resolve("Repository.java"), 1, query, violations);
        assertThat(violations)
                .extracting(Violation::file)
                .containsExactly(before, after, JAVA.resolve("Repository.java"));
    }

    @Test
    void shouldRecognizeTheSharedCopiedIdentityMatchOnlyWithItsProviderBinding() {
        assertThat(REVIEWED_COPIED_IDENTITY)
                .as("the pinned copied identity match")
                .isTrue();
        List<Violation> violations = new ArrayList<>();
        String query = "SELECT copy.id FROM review_item_copied_identity copy"
                + " JOIN jsonb_array_elements(CAST(:copies AS jsonb)) person ON " + CopiedIdentityMatch.PERSON;
        scan(Path.of("fixture"), 1, query, violations);
        assertThat(violations).isEmpty();

        scan(
                Path.of("fixture"),
                1,
                query.replace("copy.provider_origin = person->>'providerOrigin' AND ", ""),
                violations);
        assertThat(violations).hasSize(1);
    }

    @Test
    void shouldRecognizeTheOutlinePersonGuardOnlyWithItsTeamAndServer() {
        assertThat(REVIEWED_OUTLINE_PERSON_GUARD)
                .as("the pinned Outline person guard")
                .isTrue();
        List<Violation> violations = new ArrayList<>();
        String query = "SELECT d.id FROM outline_document d WHERE d.workspace_id = :workspaceId "
                + OutlineDocumentRepository.PERSON_PROJECTION_GUARD;
        scan(Path.of("fixture"), 1, query, violations);
        assertThat(violations).isEmpty();

        scan(Path.of("fixture"), 1, query.replace("p.outline_origin=:#{#source.origin()}", "TRUE"), violations);
        assertThat(violations).isNotEmpty();
    }

    private static String normalized(String sql) {
        return SourceSql.normalized(sql).toLowerCase(Locale.ROOT).replace("\"", "");
    }

    private static String fingerprint(String text) {
        return ProvenanceDigest.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void scanQueryMethods(List<Violation> violations) throws IOException {
        for (JavaClass type : classes) {
            var methods = type.getMethods();
            for (var method : methods) {
                var queries = NativeQueryCommentArchTest.queryStrings(method);
                var derived = DERIVED.matcher(method.getName());
                boolean derivedLookup = queries.isEmpty()
                        && derived.matches()
                        && NATIVE_ID.matcher(derived.group(1)).find()
                        && type.isAssignableTo(Repository.class)
                        && method.getModifiers().contains(JavaModifier.ABSTRACT);
                if (!derivedLookup
                        && queries.values().stream()
                                .noneMatch(query -> NATIVE_ID.matcher(query).find())) continue;
                Path file = JAVA.resolve(type.getName().split("\\$", 2)[0].replace('.', '/') + ".java");
                long line = lineOfMethod(file, method.getName());
                for (String query : queries.values()) scan(file, line, query, violations);
                if (!derivedLookup) continue;
                for (String branch : OR.split(derived.group(1), -1)) {
                    var parts = List.of(AND.split(branch, -1));
                    if (parts.stream().anyMatch(part -> DERIVED_ID.matcher(part).matches())
                            && parts.stream()
                                    .noneMatch(part ->
                                            DERIVED_PROVIDER.matcher(part).matches())) {
                        violations.add(new Violation(file, line, branch, method.getName()));
                    }
                }
            }
        }
    }

    private static long lineOfMethod(Path file, String method) throws IOException {
        var declaration = Pattern.compile("\\b" + Pattern.quote(method) + "\\s*\\(");
        var lines = Files.readAllLines(file);
        for (int index = 0; index < lines.size(); index++) {
            if (declaration.matcher(lines.get(index)).find()) return index + 1L;
        }
        return 1;
    }

    private static void scanJava(List<Violation> violations) throws IOException {
        List<Path> candidates = new ArrayList<>();
        try (var files = Files.walk(JAVA)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java"))
                    .sorted()
                    .toList()) {
                if (NATIVE_ID.matcher(Files.readString(file)).find()) candidates.add(file);
            }
        }
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var manager = compiler.getStandardFileManager(null, null, null)) {
            var task = (JavacTask) compiler.getTask(
                    null, manager, null, List.of("-proc:none"), null, manager.getJavaFileObjectsFromPaths(candidates));
            var positions = Trees.instance(task).getSourcePositions();
            for (var unit : task.parse()) {
                Path file = Path.of(unit.getSourceFile().getName());
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitAnnotation(AnnotationTree tree, Void unused) {
                        String name = tree.getAnnotationType().toString();
                        return QUERY_ANNOTATIONS.contains(name.substring(name.lastIndexOf('.') + 1))
                                ? null
                                : super.visitAnnotation(tree, null);
                    }

                    @Override
                    public Void visitLiteral(LiteralTree tree, Void unused) {
                        if (tree.getValue() instanceof String sql
                                && NATIVE_ID.matcher(sql).find()) {
                            long line = unit.getLineMap().getLineNumber(positions.getStartPosition(unit, tree));
                            NativeIdProviderBindingArchTest.scan(file, line, sql, violations);
                        }
                        return super.visitLiteral(tree, null);
                    }
                }.scan(unit, null);
            }
        }
    }

    private static void scanMigration(Path file, long line, String sql, List<Violation> violations) {
        // A migration's dollar-quoted function body contains statements, not a value in a comparison.
        var bodies = FUNCTION_BODY.matcher(sql);
        while (bodies.find()) {
            scan(file, line + sql.substring(0, bodies.start(2)).lines().count() - 1, bodies.group(2), violations);
        }
        scan(file, line, sql, violations);
    }

    private static final class Scope {
        private boolean predicate;
        private int branch;
        private final boolean negated;

        Scope(@Nullable Scope parent, boolean negated) {
            this.predicate = parent != null && parent.predicate;
            this.negated = negated || (parent != null && parent.negated);
        }
    }

    private record Position(
            Scope scope, int branch, @Nullable Position parent) {

        boolean providesFor(Position at) {
            return scope == at.scope ? branch == at.branch : at.parent != null && providesFor(at.parent);
        }
    }

    private record Binding(String qualifier, String value, Position at) {
        boolean covers(String name) {
            return qualifier.equals(name);
        }
    }

    /** Two relations that agree on one part of the provider, its type or its origin. */
    private record SamePart(String part, String left, String right, Position at) {
        boolean relates(String one, String other) {
            return (left.equals(one) && right.equals(other)) || (left.equals(other) && right.equals(one));
        }
    }

    private record Match(
            String predicate, String left, @Nullable String right, Position at) {}

    private static void scan(Path file, long line, String raw, List<Violation> violations) {
        if (!NATIVE_ID.matcher(raw).find()) return;
        String sql = normalized(raw);
        String predicates = REVIEWED_MONITOR_SCOPE ? sql.replace(MONITOR_SCOPE, "(true)") : sql;
        if (REVIEWED_WORKSPACE_MONITOR_SCOPE
                && file.startsWith(CHANGELOG)
                && file.getFileName().toString().matches("[0-9]{14}-.*[.]xml")
                && file.getFileName().toString().compareTo("20261229225700") < 0) {
            predicates = predicates.replace(WORKSPACE_MONITOR_SCOPE, "(true)");
        }
        if (REVIEWED_RETAINED_SCOPE) predicates = predicates.replace(RETAINED_SCOPE, "(true)");
        if (REVIEWED_COPIED_IDENTITY) predicates = predicates.replace(COPIED_IDENTITY, "(true)");
        if (REVIEWED_OUTLINE_PERSON_GUARD) predicates = predicates.replace(OUTLINE_PERSON_GUARD, "and (true)");
        var scopes = new ArrayDeque<Position>();
        scopes.push(new Position(new Scope(null, false), 0, null));
        var matches = new ArrayList<Match>();
        var bindings = new ArrayList<Binding>();
        var sameParts = new ArrayList<SamePart>();
        var tokens = TOKEN.matcher(predicates);
        boolean not = false;
        while (tokens.find()) {
            Position at = scopes.element();
            Scope scope = at.scope();
            switch (tokens.group()) {
                case "(" -> scopes.push(new Position(new Scope(scope, not), 0, at));
                case ")" -> {
                    if (scopes.size() > 1) scopes.pop();
                }
                case "select", "union", "intersect", "except", ";" -> {
                    scopes.pop();
                    scopes.push(new Position(new Scope(null, false), 0, null));
                }
                case "where", "on", "having", "and" -> scope.predicate = true;
                case "or" -> {
                    scope.predicate = true;
                    scopes.pop();
                    scopes.push(new Position(scope, ++scope.branch, at.parent()));
                }
                case "returning", "set", "order", "group", "values" -> scope.predicate = false;
                default -> {
                    if (!scope.predicate) continue;
                    String nativeId = tokens.group("native");
                    String provider = tokens.group("provider");
                    String identity = tokens.group("identity");
                    if (nativeId != null) {
                        String other = tokens.group("other");
                        matches.add(new Match(
                                tokens.group().strip(),
                                qualifier(nativeId),
                                other == null ? null : qualifier(other.replaceFirst("^cast\\(\\s*", "")),
                                at));
                    } else if (provider != null && !scope.negated && !not) {
                        String stem = provider.replaceFirst(PROVIDER + "$", "");
                        String value = Objects.requireNonNull(tokens.group("value"));
                        if (!value.equals(provider)) bindings.add(new Binding(stem, value, at));
                    } else if (identity != null && !scope.negated && !not) {
                        sameParts.add(new SamePart(
                                Objects.requireNonNull(tokens.group("part")),
                                qualifier(identity),
                                qualifier(Objects.requireNonNull(tokens.group("same"))),
                                at));
                    }
                }
            }
            not = tokens.group().equals("not");
        }
        for (Match match : matches) {
            if (!isBound(match, bindings) && !isBoundByTypeAndOrigin(match, sameParts))
                violations.add(new Violation(file, line, match.predicate(), sql));
        }
    }

    private static boolean isBound(Match match, List<Binding> bindings) {
        return bindings.stream()
                .filter(binding -> binding.at().providesFor(match.at()))
                .anyMatch(binding -> {
                    String other = match.right();
                    if (other == null) return binding.covers(match.left());
                    return (binding.covers(match.left()) && sameProvider(binding.value(), other))
                            || (binding.covers(other) && sameProvider(binding.value(), match.left()));
                });
    }

    /** {@code identity_provider} holds the type and the origin unique together, so both name one provider. */
    private static boolean isBoundByTypeAndOrigin(Match match, List<SamePart> sameParts) {
        String left = match.left();
        String right = match.right();
        if (right == null || left.isEmpty() || right.isEmpty() || left.equals(right)) return false;
        return sameParts.stream()
                        .filter(same -> same.relates(left, right) && same.at().providesFor(match.at()))
                        .map(SamePart::part)
                        .distinct()
                        .count()
                == 2;
    }

    private static boolean sameProvider(String value, String qualifier) {
        return !qualifier.isEmpty() && value.matches(Pattern.quote(qualifier) + PROVIDER);
    }

    private static String qualifier(String column) {
        return column.substring(0, column.lastIndexOf('.') + 1);
    }
}
