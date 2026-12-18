package de.tum.cit.aet.hephaestus.architecture;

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
import java.util.TreeSet;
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
    private static final Path INTEGRATION = Path.of("src/main/java/de/tum/cit/aet/hephaestus/integration");
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    /**
     * The integration packages that are not a provider adapter: the neutral kernel and the identity module. Every other
     * folder under {@code integration/} is an adapter or a provider family, so a new adapter is exempt by its place.
     */
    private static final Set<String> KERNEL = Set.of("core", "identity");

    private static final Set<String> PROVIDERS = Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE", "FIGMA", "APOLLON");
    private static final Pattern KIND = Pattern.compile("\\bscm\\.[a-z_]+");
    private static final Pattern PROVIDER = Pattern.compile("\\b(?:" + String.join("|", PROVIDERS) + ")\\b");

    /** javac inlines the inbox header names even when a caller spells out the package instead of importing it. */
    @Test
    void shouldKeepTheIntegrationCoreFreeOfAdapterReferences() throws IOException {
        try (Stream<Path> files = Files.walk(INTEGRATION.resolve("core"))) {
            var sources =
                    files.filter(path -> path.toString().endsWith(".java")).toList();
            assertThat(sources).isNotEmpty();
            for (var unit : parse(sources)) {
                assertThat(adapterReferences(unit))
                        .as(unit.getSourceFile().getName())
                        .isEmpty();
            }
        }
    }

    @Test
    void shouldDetectBothWaysToNameAnAdapterConstant() throws IOException {
        var unit = parse("""
                package de.tum.cit.aet.hephaestus.integration.core;
                import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.Route.ID;
                class Event {
                    String header = de.tum.cit.aet.hephaestus.integration.outline.Controller.ROUTE;
                    String example = "de.tum.cit.aet.hephaestus.integration.slack.Route.ID";
                }
                """);
        assertThat(adapterReferences(unit)).containsExactly("outline", "scm");
    }

    private static Set<String> adapterReferences(CompilationUnitTree unit) {
        Set<String> references = new TreeSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                if (node.getExpression().toString().equals("de.tum.cit.aet.hephaestus.integration")
                        && !node.getIdentifier().contentEquals("core")) {
                    references.add(node.getIdentifier().toString());
                }
                return super.visitMemberSelect(node, null);
            }
        }.scan(unit, null);
        return references;
    }

    @Test
    void shouldAddNoProviderNameOutsideTheAdapters() throws IOException {
        var counts = new TreeMap<String, Integer>();
        Path root = PRODUCTION_SOURCES.toAbsolutePath();
        for (CompilationUnitTree unit : parse(coreSources())) {
            String file = root.relativize(Path.of(unit.getSourceFile().toUri()))
                    .toString()
                    .replace('\\', '/');
            names(unit).forEach((name, count) -> counts.put(file + " " + name, count));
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
    void shouldTreatEveryIntegrationFolderButTheKernelAsAnAdapter() throws IOException {
        try (Stream<Path> folders = Files.list(INTEGRATION)) {
            assertThat(folders.filter(Files::isDirectory)
                            .map(folder -> folder.getFileName().toString())
                            .toList())
                    .as("the kernel folders exist, so the exemption does not widen silently")
                    .containsAll(KERNEL);
        }
        assertThat(coreSources())
                .as("an adapter's sources are exempt, the kernel's are not")
                .noneMatch(source -> source.startsWith(INTEGRATION.resolve("slack")))
                .anyMatch(source -> source.startsWith(INTEGRATION.resolve("core")));
    }

    private static List<Path> coreSources() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !inAdapter(path))
                    .sorted()
                    .toList();
        }
    }

    private static boolean inAdapter(Path source) {
        if (!source.startsWith(INTEGRATION) || INTEGRATION.equals(source.getParent())) return false;
        return !KERNEL.contains(INTEGRATION.relativize(source).getName(0).toString());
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
