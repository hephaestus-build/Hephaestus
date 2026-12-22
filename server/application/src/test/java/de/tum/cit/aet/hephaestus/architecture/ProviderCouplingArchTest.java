package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;
import static de.tum.cit.aet.hephaestus.architecture.JavaSources.parse;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Production code outside the provider adapters names no source-control item kind and no provider (ADR 0095). A core
 * class that branches on {@code "scm.pull_request"} or on {@code GITHUB} serves one provider family, so a new
 * integration needs an edit there. The adapter declares what its kinds can do, and the core reads that declaration.
 *
 * <p>The baseline {@code provider-coupling.txt} lists each name and its exact count per file. {@code
 * provider-coupling-scm.txt} does the same for the source-control code that GitHub and GitLab share. That code may name
 * source-control items, because they are its subject, but a provider name there is a missing port.
 * The architecture debt gate lets both lists only shrink.
 *
 * <p>javac inlines string constants, so this reads the source, not the bytecode. It counts string literals, including
 * SQL in text blocks, and identifiers. Comments do not count.
 */
@Tag("architecture")
class ProviderCouplingArchTest {
    private static final Path SOURCES = Path.of("src/main/java");

    /**
     * The eight families that may name a provider, in any owner. Submission holds work a team submits itself (ADR 0165).
     * Figma and Apollon read the documents their hosts capture. Source control has two providers, so only its packages
     * in {@link #SCM_ADAPTERS} are an adapter.
     */
    private static final Set<String> FAMILIES =
            Set.of("scm", "slack", "outline", "figma", "apollon", "chat", "docs", "submission");

    private static final String SCM = "scm";
    private static final Set<String> SCM_ADAPTERS = Set.of("github", "gitlab");

    private static final Path ROOT = Path.of(ArchitectureTestConstants.BASE_PACKAGE.replace('.', '/'));

    private static final Set<String> PROVIDERS = Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE", "FIGMA", "APOLLON");
    private static final Pattern KIND = Pattern.compile("\\bscm\\.[a-z_]+");
    private static final Pattern PROVIDER = Pattern.compile("\\b(?:" + String.join("|", PROVIDERS) + ")\\b");

    @Test
    void shouldAddNoProviderNameOutsideTheAdapters() throws IOException {
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling",
                counted(path -> !inFamily(path), name -> true),
                "Provider names outside the adapters. Read the trait from the item descriptor or the adapter's port"
                        + " instead of naming a kind or a provider, and lower or remove the line of a name you removed");
    }

    @Test
    void shouldAddNoProviderNameToTheCodeThatSourceControlProvidersShare() throws IOException {
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling-scm",
                counted(ProviderCouplingArchTest::inSharedScm, PROVIDERS::contains),
                "Provider names in shared source-control code. Move the difference to a class in a github or gitlab"
                        + " package, behind a port, and lower or remove the line of a name you removed");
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
    void shouldCountKindsAndProvidersInLiteralsAndIdentifiersButNotInComments() throws IOException {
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
        assertThat(names(unit)).isEqualTo(Map.of("scm.pull_request", 2, "GITHUB", 2, "GITLAB", 1, "SLACK", 1));
    }

    @Test
    void shouldExcludeOnlyTheFamilies() throws IOException {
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
            assertThat(inFamily(Path.of("other", "work", family, "Probe.java")))
                    .isFalse();
        }
        for (String neutral : Set.of("connections/connection", "work/api", "delivery/spi", "workspaces/spi")) {
            assertThat(checked)
                    .as("neutral sources in %s", neutral)
                    .anyMatch(source -> source.startsWith(SOURCES.resolve(ROOT).resolve(neutral)));
        }
    }

    /** One entry for each wanted name in each selected file, with its count. */
    private static List<String> counted(Predicate<Path> selected, Predicate<String> wanted) throws IOException {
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
                names(unit).forEach((name, count) -> {
                    if (wanted.test(name)) entries.add(file + " " + name + " x" + count);
                });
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

    private static boolean inSharedScm(Path source) {
        return inFamily(source)
                && source.getName(ROOT.getNameCount() + 1).toString().equals(SCM)
                && StreamSupport.stream(source.spliterator(), false)
                        .map(Path::toString)
                        .noneMatch(SCM_ADAPTERS::contains);
    }

    private static boolean inFamily(Path source) {
        return source.startsWith(ROOT)
                && source.getNameCount() > ROOT.getNameCount() + 2
                && FAMILIES.contains(source.getName(ROOT.getNameCount() + 1).toString());
    }

    /** Each kind or provider that the unit names, with how often. */
    private static Map<String, Integer> names(CompilationUnitTree unit) {
        var counts = new TreeMap<String, Integer>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitLiteral(LiteralTree node, Void unused) {
                if (node.getValue() instanceof String text) {
                    KIND.matcher(text).results().forEach(match -> counts.merge(match.group(), 1, Integer::sum));
                    PROVIDER.matcher(text).results().forEach(match -> counts.merge(match.group(), 1, Integer::sum));
                }
                return super.visitLiteral(node, null);
            }

            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                count(node.getName().toString());
                return super.visitIdentifier(node, null);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                count(node.getIdentifier().toString());
                return super.visitMemberSelect(node, null);
            }

            @Override
            public Void visitVariable(VariableTree node, Void unused) {
                count(node.getName().toString());
                return super.visitVariable(node, null);
            }

            private void count(String name) {
                if (PROVIDERS.contains(name)) counts.merge(name, 1, Integer::sum);
            }
        }.scan(unit, null);
        return counts;
    }
}
