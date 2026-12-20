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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Production code outside the provider adapters names no source-control item kind and no provider (ADR 0095). A core
 * class that branches on {@code "scm.pull_request"} or on {@code GITHUB} serves one provider family, so a new
 * integration needs an edit there. The adapter declares what its kinds can do, and the core reads that declaration.
 *
 * <p>The baseline {@code provider-coupling.txt} lists each name and its exact count per file.
 * The architecture debt gate requires a reason for a new name or a higher count.
 *
 * <p>javac inlines string constants, so this reads the source, not the bytecode. It counts string literals, including
 * SQL in text blocks, and identifiers. Comments do not count.
 */
@Tag("architecture")
class ProviderCouplingArchTest {
    private static final Path SOURCES = Path.of("src/main/java");

    /**
     * The eight families that may name a provider, in any owner. Submission holds work a team submits itself (ADR 0165).
     * Figma and Apollon read the documents their hosts capture.
     */
    private static final Set<String> FAMILIES =
            Set.of("scm", "slack", "outline", "figma", "apollon", "chat", "docs", "submission");

    private static final Path ROOT = Path.of(ArchitectureTestConstants.BASE_PACKAGE.replace('.', '/'));

    private static final Set<String> PROVIDERS = Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE", "FIGMA", "APOLLON");
    private static final Pattern KIND = Pattern.compile("\\bscm\\.[a-z_]+");
    private static final Pattern PROVIDER = Pattern.compile("\\b(?:" + String.join("|", PROVIDERS) + ")\\b");

    @Test
    void shouldAddNoProviderNameOutsideTheAdapters() throws IOException {
        var counts = new TreeMap<String, Integer>();
        for (Path sources : PRODUCTION_SOURCES) {
            Path root = sources.toAbsolutePath();
            for (CompilationUnitTree unit : parse(coreSources(sources))) {
                String file = root.relativize(Path.of(unit.getSourceFile().toUri()))
                        .toString()
                        .replace('\\', '/');
                names(unit).forEach((name, count) -> counts.put(file + " " + name, count));
            }
        }
        LegacyBoundaryBaseline.assertMatches(
                "provider-coupling",
                counts.entrySet().stream()
                        .map(entry -> entry.getKey() + " x" + entry.getValue())
                        .toList(),
                "Provider names outside the adapters. Read the trait from the item descriptor or the adapter's port"
                        + " instead of naming a kind or a provider, and lower or remove the line of a name you removed");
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
    void shouldExcludeOnlyAdapterSources() throws IOException {
        var checked = coreSources(SOURCES);
        for (String family : FAMILIES) {
            try (var files = Files.walk(SOURCES)) {
                assertThat(files.map(SOURCES::relativize).filter(ProviderCouplingArchTest::inAdapter))
                        .as("adapter sources of %s", family)
                        .anyMatch(path -> path.toString().endsWith(".java")
                                && path.getName(ROOT.getNameCount() + 1)
                                        .toString()
                                        .equals(family));
            }
            assertThat(inAdapter(ROOT.resolve("work").resolve(family).resolve("Probe.java")))
                    .isTrue();
            assertThat(inAdapter(ROOT.resolve("work").resolve(family + "Extra").resolve("Probe.java")))
                    .isFalse();
            assertThat(inAdapter(ROOT.resolve(family).resolve("work").resolve("Probe.java")))
                    .isFalse();
            assertThat(inAdapter(Path.of("other", "work", family, "Probe.java")))
                    .isFalse();
        }
        for (String neutral : Set.of("connections/connection", "work/api", "delivery/spi", "workspaces/spi")) {
            assertThat(checked)
                    .as("neutral sources in %s", neutral)
                    .anyMatch(source -> source.startsWith(SOURCES.resolve(ROOT).resolve(neutral)));
        }
    }

    private static List<Path> coreSources(Path sources) throws IOException {
        try (Stream<Path> files = Files.walk(sources)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !inAdapter(sources.relativize(path)))
                    .sorted()
                    .toList();
        }
    }

    private static boolean inAdapter(Path source) {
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
