package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static de.tum.cit.aet.hephaestus.architecture.JavaSources.parse;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.PackageTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Production code outside the provider adapters names no source-control item kind and no provider (ADR 0095). A core
 * class that branches on {@code "scm.pull_request"} or on {@code GITHUB} serves one provider family, so a new
 * integration needs an edit there. The adapter declares what its kinds can do, and the core reads that declaration.
 *
 * <p>The baseline {@code provider-coupling.txt} lists each name per file. Two lists have a stricter
 * rule: {@code provider-coupling-connections.txt} for the shared code of Connections, and {@code
 * provider-coupling-scm.txt} for the source-control code that GitHub and GitLab share. There a provider counts in any
 * case and inside a longer name, so {@code GitLabConfig}, {@code findActiveGitLab} and {@code "github"} count too.
 * The architecture debt gate lets the lists only shrink.
 *
 * <p>javac inlines string constants, so this reads the source, not the bytecode. It counts string literals, including
 * SQL in text blocks, and names. Comments do not count.
 */
@Tag("architecture")
class ProviderCouplingArchTest {
    private static final Path SOURCES = Path.of("src/main/java");

    /**
     * The seven families that may name a provider, in any owner. Submission holds work a team submits itself (ADR 0165).
     * Figma reads the documents its host captures. Source control has two providers, so only its packages
     * in {@link #SCM_ADAPTERS} are an adapter.
     */
    private static final Set<String> FAMILIES =
            Set.of("scm", "slack", "outline", "figma", "chat", "docs", "submission");

    private static final String SCM = "scm";
    private static final Set<String> SCM_ADAPTERS = ProviderAdapters.KINDS.stream()
            .filter(kind -> kind.family() == IntegrationFamily.SCM)
            .map(IntegrationKind::path)
            .collect(Collectors.toUnmodifiableSet());

    private static final Path ROOT = Path.of(ArchitectureTestConstants.BASE_PACKAGE.replace('.', '/'));

    private static final String CONNECTIONS = "connections";

    /** Each connected tool, so a new one counts from its first day. */
    private static final Set<String> PROVIDERS =
            ProviderAdapters.KINDS.stream().map(IntegrationKind::name).collect(Collectors.toUnmodifiableSet());

    private static final Pattern KIND = Pattern.compile("\\bscm\\.[a-z_]+");
    private static final Pattern PROVIDER = Pattern.compile("\\b(?:" + String.join("|", PROVIDERS) + ")\\b");
    private static final Pattern INSIDE = ProviderAdapters.NAME;

    @Test
    void shouldAddNoProviderNameOutsideTheAdapters() throws IOException {
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling",
                entries(path -> !inFamily(path) && !path.startsWith(ROOT.resolve(CONNECTIONS)), PROVIDER),
                "Provider names outside the adapters. Read the trait from the item descriptor or the adapter's port"
                        + " instead of naming a kind or a provider, and remove the line of a name you removed");
    }

    @Test
    void shouldAddNoToolNameToTheSharedCodeOfConnections() throws IOException {
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling-connections",
                entries(ProviderCouplingArchTest::inSharedConnections, INSIDE),
                "Tool names in the shared code of Connections. Ask the tool's adapter, or let the tool declare what it"
                        + " can do, and remove the line of a name you removed");
    }

    @Test
    void shouldAddNoProviderNameToTheCodeThatSourceControlProvidersShare() throws IOException {
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling-scm",
                entries(ProviderCouplingArchTest::inSharedScm, INSIDE).stream()
                        .filter(entry -> !entry.contains(" scm."))
                        .toList(),
                "Provider names in shared source-control code. Move the difference to a class in a github or gitlab"
                        + " package, behind a port, and remove the line of a name you removed");
    }

    /** The rule finds a settings type by its tool's name. The type of a tool also stays out of all other shared code. */
    @Test
    void shouldReadTheSettingsOfOneToolOnlyInItsFolder() throws IOException {
        var settings = new TreeSet<String>();
        for (Path source : sources(SOURCES, path -> path.startsWith(ROOT.resolve(CONNECTIONS)))) {
            if (Files.readString(source).contains("implements ConnectionConfig")) {
                settings.add(source.getFileName().toString().replace(".java", ""));
            }
        }
        assertThat(settings).isNotEmpty().allMatch(name -> INSIDE.matcher(name).find());
        assertThat(entries(
                        path -> !inFamily(path) && !path.startsWith(ROOT.resolve(CONNECTIONS)),
                        Pattern.compile("\\b(?:" + String.join("|", settings) + ")\\b")))
                .filteredOn(entry -> !entry.contains(" scm."))
                .isEmpty();
    }

    @Test
    void shouldTreatOnlyTheFoldersOfOneToolAsAdaptersInConnections() {
        var connections = ROOT.resolve(CONNECTIONS);
        var contract = connections.resolve("contract");
        var outline = contract.resolve("outline").resolve("Probe.java");
        assertThat(ownContract(outline, "OUTLINE")).isTrue();
        assertThat(ownContract(outline, "GITHUB")).isFalse();
        assertThat(ownContract(contract.resolve("Probe.java"), "OUTLINE")).isFalse();
        assertThat(ownContract(connections.resolve("connection").resolve("Probe.java"), "OUTLINE"))
                .isFalse();
        assertThat(inSharedConnections(connections.resolve("Probe.java"))).isTrue();
        assertThat(inSharedConnections(connections.resolve("connection").resolve("Probe.java")))
                .isTrue();
        assertThat(inSharedConnections(connections.resolve("provider").resolve("Probe.java")))
                .isTrue();
        assertThat(inSharedConnections(
                        connections.resolve("provider").resolve("github").resolve("Probe.java")))
                .isFalse();
        assertThat(inSharedConnections(
                        connections.resolve("provider").resolve("slack").resolve("Probe.java")))
                .isFalse();
        assertThat(inSharedConnections(
                        connections.resolve("webhook").resolve("slack").resolve("Probe.java")))
                .isTrue();
        assertThat(inSharedConnections(ROOT.resolve("work").resolve("Probe.java")))
                .isFalse();
    }

    @Test
    void shouldFindAToolInsideANameAndInAnyCase() throws IOException {
        var unit = parse("""
                package de.tum.cit.aet.hephaestus.connections.slack;
                import com.github.library.Cache;
                import de.tum.cit.aet.hephaestus.connections.outline.Subscriptions;
                /** Only a comment names Figma. */
                class Fixture {
                    boolean settings(Object config) {
                        return config instanceof GitLabConfig;
                    }
                    Object findActiveGitLabConfig(Fixture reader) {
                        return reader.findActiveGitLabConfig(null);
                    }
                    java.util.function.Supplier<Object> later = this::slackTeam;
                    String route = "github" + "https://GitHub.com and github.?.?.>";
                    @WorkspaceAgnostic("GitLab sync reads it")
                    interface GitHubPort {}
                }
                """);
        assertThat(names(unit, INSIDE)).isEqualTo(Set.of("GITLAB", "GITHUB", "SLACK", "OUTLINE"));
    }

    @Test
    void shouldTreatOnlyTheProviderPackagesOfSourceControlAsAdapters() {
        var work = ROOT.resolve("work").resolve(SCM);
        assertThat(inSharedScm(work.resolve("Probe.java"))).isTrue();
        assertThat(inSharedScm(work.resolve("domain").resolve("Probe.java"))).isTrue();
        assertThat(inSharedScm(work.resolve("github").resolve("Probe.java"))).isFalse();
        assertThat(inSharedScm(work.resolve("sync").resolve("gitlab").resolve("Probe.java")))
                .isFalse();
        assertThat(inSharedScm(ROOT.resolve("work").resolve("slack").resolve("Probe.java")))
                .isFalse();
        assertThat(inSharedScm(ROOT.resolve("work").resolve("api").resolve("Probe.java")))
                .isFalse();
    }

    @Test
    void shouldFindKindsAndProvidersInLiteralsAndIdentifiersButNotInComments() throws IOException {
        var unit = parse("""
                package de.tum.cit.aet.hephaestus.practices;
                // A comment that names scm.pull_request and GITHUB does not count.
                class Fixture {
                    enum Destination { GITHUB, APP }
                    static final String SQL = \"""
                        SELECT 1 FROM item WHERE kind = 'scm.pull_request' AND provider = 'GITLAB'
                        \""";
                    boolean onWork(String kind, Destination destination) {
                        return kind.equals("scm.pull_request") || destination == Destination.GITHUB;
                    }
                    boolean slack(Object provider) {
                        return provider.toString().equals("SLACK") || "github".equals(provider) || SLACKER == null;
                    }
                    static final Object SLACKER = null;
                }
                """);
        assertThat(names(unit, PROVIDER)).isEqualTo(Set.of("scm.pull_request", "GITHUB", "GITLAB", "SLACK"));
    }

    @Test
    void shouldExcludeOnlyTheFamiliesAndDeclaredProviderFolders() throws IOException {
        var work = ROOT.resolve("work");
        assertThat(inFamily(work.resolve("provider/github/Probe.java"))).isTrue();
        assertThat(inFamily(work.resolve("provider/unknown/Probe.java"))).isFalse();
        assertThat(inFamily(work.resolve("provider/Probe.java"))).isFalse();
        assertThat(inFamily(work.resolve("support/github/Probe.java"))).isFalse();
        var checked = sources(SOURCES, path -> !inFamily(path));
        for (String family : FAMILIES) {
            try (var files = Files.walk(SOURCES)) {
                assertThat(files.map(SOURCES::relativize).filter(ProviderCouplingArchTest::inFamily))
                        .as("adapter sources of %s", family)
                        .anyMatch(path -> path.toString().endsWith(".java")
                                && path.getName(ROOT.getNameCount() + 1)
                                        .toString()
                                        .equals(family));
            }
            assertThat(inFamily(ROOT.resolve("work").resolve(family).resolve("Probe.java")))
                    .isTrue();
            assertThat(inFamily(ROOT.resolve("work").resolve(family + "Extra").resolve("Probe.java")))
                    .isFalse();
            assertThat(inFamily(ROOT.resolve(family).resolve("work").resolve("Probe.java")))
                    .isFalse();
            assertThat(inFamily(Path.of("other", "work", family, "Probe.java"))).isFalse();
        }
        for (String neutral : Set.of("connections/connection", "work/api", "actions/spi", "workspaces/spi")) {
            assertThat(checked)
                    .as("neutral sources in %s", neutral)
                    .anyMatch(source -> source.startsWith(SOURCES.resolve(ROOT).resolve(neutral)));
        }
    }

    @Test
    void shouldNameOnlyTheToolOfTheAdapter() throws IOException {
        var violations = new TreeSet<String>();
        for (var unit : parse(sources(
                SOURCES,
                path -> path.startsWith(ROOT)
                        && ROOT.relativize(path).getNameCount() >= 3
                        && ROOT.relativize(path).getName(1).toString().equals("provider")))) {
            var path = SOURCES.toAbsolutePath()
                    .relativize(Path.of(unit.getSourceFile().toUri()));
            for (var tool : otherTools(path, unit)) violations.add(path + " names " + tool);
        }
        assertThat(violations)
                .as("A shared port names no tool. An adapter names only its own tool")
                .isEmpty();
    }

    @Test
    void shouldRefuseBothSourceReferencesAndNamesInStoredQueries() throws IOException {
        var shared = ROOT.resolve("work/integrations/Query.java");
        var adapter = ROOT.resolve("work/integrations/github/Query.java");
        var unit = parse("""
                import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.Client;
                class Query {
                    Object kind = IntegrationKind.GITHUB;
                    String sql = "select 1 where provider = 'outline'";
                    void loadSlackSettings() {}
                    String setting = "hephaestus.figma.enabled";
                }
                """);
        assertThat(otherTools(shared, unit)).containsExactlyInAnyOrder("GITHUB", "GITLAB", "OUTLINE", "SLACK", "FIGMA");
        assertThat(otherTools(adapter, unit)).containsExactlyInAnyOrder("GITLAB", "OUTLINE", "SLACK", "FIGMA");
    }

    private static Set<String> otherTools(Path source, CompilationUnitTree unit) {
        var found = names(unit, INSIDE);
        found.retainAll(PROVIDERS);
        found.remove(ProviderAdapters.tool(source).toUpperCase(Locale.ROOT));
        return found;
    }

    /** One entry for each name in each selected file. */
    private static List<String> entries(Predicate<Path> selected, Pattern provider) throws IOException {
        var entries = new ArrayList<String>();
        for (Path sources : PRODUCTION_SOURCES) {
            List<Path> files = sources(sources, selected);
            // A module can have no such file, and the compiler refuses an empty list.
            if (files.isEmpty()) continue;
            Path root = sources.toAbsolutePath();
            for (CompilationUnitTree unit : parse(files)) {
                String file = root.relativize(Path.of(unit.getSourceFile().toUri()))
                        .toString()
                        .replace('\\', '/');
                names(unit, provider).stream()
                        .filter(name -> !ownContract(Path.of(file), name))
                        .forEach(name -> entries.add(file + " " + name));
            }
        }
        return entries;
    }

    private static List<Path> sources(Path sources, Predicate<Path> selected) throws IOException {
        try (Stream<Path> files = Files.walk(sources)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> selected.test(sources.relativize(path)))
                    .sorted()
                    .toList();
        }
    }

    /** A contract may name only the tool of its own folder. The parent contract belongs to the core. */
    private static boolean ownContract(Path file, String name) {
        return PROVIDERS.contains(name)
                && ROOT.resolve(CONNECTIONS)
                        .resolve("contract")
                        .resolve(name.toLowerCase(Locale.ROOT))
                        .equals(file.getParent());
    }

    private static boolean inSharedConnections(Path source) {
        return source.startsWith(ROOT.resolve(CONNECTIONS))
                && ProviderAdapters.tool(source).isEmpty();
    }

    private static boolean inSharedScm(Path source) {
        return inFamily(source)
                && !source.startsWith(ROOT.resolve(CONNECTIONS))
                && source.getName(ROOT.getNameCount() + 1).toString().equals(SCM)
                && StreamSupport.stream(source.spliterator(), false)
                        .map(Path::toString)
                        .noneMatch(SCM_ADAPTERS::contains);
    }

    private static boolean inFamily(Path source) {
        if (!source.startsWith(ROOT)) return false;
        Path part = ROOT.relativize(source);
        if (part.getNameCount() < 3) return false;
        String folder = part.getName(1).toString();
        return FAMILIES.contains(folder) || !ProviderAdapters.tool(source).isEmpty();
    }

    /** Each kind, and each match of {@code provider} in upper case, that the unit names. */
    private static Set<String> names(CompilationUnitTree unit, Pattern provider) {
        var found = new TreeSet<String>();
        new TreeScanner<Void, Void>() {
            // The package of a file is its folder, which decides whether the file is checked.
            @Override
            public Void visitPackage(PackageTree node, Void unused) {
                return null;
            }

            // Libraries come from com.github and io.github.
            @Override
            public Void visitImport(ImportTree node, Void unused) {
                boolean ours =
                        node.getQualifiedIdentifier().toString().startsWith(ArchitectureTestConstants.BASE_PACKAGE);
                return ours ? super.visitImport(node, null) : null;
            }

            // Its text explains a query to the reader, as a comment does.
            @Override
            public Void visitAnnotation(AnnotationTree node, Void unused) {
                boolean explains = node.getAnnotationType().toString().equals("WorkspaceAgnostic");
                return explains ? null : super.visitAnnotation(node, null);
            }

            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof String text) {
                    KIND.matcher(text).results().forEach(match -> found.add(match.group()));
                    collectName(text);
                }
                return super.visitLiteral(node, null);
            }

            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                collectName(node.getName());
                return super.visitIdentifier(node, null);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                collectName(node.getIdentifier());
                return super.visitMemberSelect(node, null);
            }

            @Override
            public Void visitMemberReference(MemberReferenceTree node, Void unused) {
                collectName(node.getName());
                return super.visitMemberReference(node, null);
            }

            @Override
            public Void visitVariable(VariableTree node, Void unused) {
                collectName(node.getName());
                return super.visitVariable(node, null);
            }

            @Override
            public Void visitMethod(MethodTree node, Void unused) {
                collectName(node.getName());
                return super.visitMethod(node, null);
            }

            @Override
            public Void visitClass(ClassTree node, Void unused) {
                collectName(node.getSimpleName());
                return super.visitClass(node, null);
            }

            private void collectName(CharSequence name) {
                provider.matcher(name)
                        .results()
                        .forEach(match -> found.add(match.group().toUpperCase(Locale.ROOT)));
            }
        }.scan(unit, null);
        return found;
    }
}
