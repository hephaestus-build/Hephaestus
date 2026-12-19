package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.JavaSources.parse;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.integration.identity.connect.RegistrationToGitProviderResolver;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.integration.core.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.reviews.integration.core.events.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItem;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.AboutRole;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    // Paths relative to the Java source root. Only these eight families are exempt, even when an owner
    // also holds part of the neutral kernel. Submission holds work a team submits itself (ADR 0165).
    // Figma and Apollon read the documents their hosts capture.
    static final Path SHARED = integrationRoot(ProviderStateVersion.class);
    private static final Path WORK = integrationRoot(TeamItem.class);
    static final Set<Path> ADAPTERS = Set.of(
            SHARED.resolve("scm"),
            SHARED.resolve("slack"),
            SHARED.resolve("outline"),
            SHARED.resolve("figma"),
            SHARED.resolve("apollon"),
            WORK.resolve("chat"),
            WORK.resolve("docs"),
            WORK.resolve("submission"));

    // Several owners can share a root. Identity owns OIDC login because core.auth must never
    // import integration types (ADR 0017).
    static final Set<Path> KERNEL = Set.copyOf(List.of(
            SHARED.resolve("core"),
            integrationRoot(ItemEventService.class).resolve("core"),
            integrationRoot(ActiveConnectionGuard.class).resolve("core"),
            integrationRoot(ReviewCommand.class).resolve("core"),
            integrationRoot(AboutRole.class).resolve("core"),
            integrationRoot(CopyDisposition.class).resolve("core"),
            integrationRoot(UsagePricingState.class).resolve("core"),
            integrationRoot(RegistrationToGitProviderResolver.class).resolve("identity")));

    private static Path integrationRoot(Class<?> marker) {
        Path path = Path.of(marker.getPackageName().replace('.', '/'));
        while (!path.endsWith("integration")) {
            path = Objects.requireNonNull(path.getParent(), marker.getName());
        }
        return path;
    }

    private static final Set<String> PROVIDERS = Set.of("GITHUB", "GITLAB", "SLACK", "OUTLINE", "FIGMA", "APOLLON");
    private static final Pattern KIND = Pattern.compile("\\bscm\\.[a-z_]+");
    private static final Pattern PROVIDER = Pattern.compile("\\b(?:" + String.join("|", PROVIDERS) + ")\\b");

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
    void shouldExcludeOnlyAdapterSources() throws IOException {
        var checked = coreSources();
        for (Path adapter : ADAPTERS) {
            Path root = PRODUCTION_SOURCES.resolve(adapter);
            try (var files = Files.walk(root)) {
                assertThat(files)
                        .as("adapter sources in %s", root)
                        .anyMatch(path -> path.toString().endsWith(".java") && !path.endsWith("package-info.java"));
            }
            assertThat(checked).noneMatch(source -> source.startsWith(root));
            Path sibling = adapter.resolveSibling(adapter.getFileName() + "Extra");
            assertThat(inAdapter(sibling.resolve("Probe.java"))).isFalse();
            assertThat(inAdapter(Path.of("other").resolve(adapter).resolve("Probe.java")))
                    .isFalse();
        }
        for (Path kernel : KERNEL) {
            assertThat(checked)
                    .as("neutral sources in %s", kernel)
                    .anyMatch(source -> source.startsWith(PRODUCTION_SOURCES.resolve(kernel))
                            && !source.endsWith("package-info.java"));
        }
        assertThat(checked).contains(PRODUCTION_SOURCES.resolve(SHARED).resolve("package-info.java"));
    }

    private static List<Path> coreSources() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !inAdapter(PRODUCTION_SOURCES.relativize(path)))
                    .sorted()
                    .toList();
        }
    }

    private static boolean inAdapter(Path source) {
        return ADAPTERS.stream().anyMatch(source::startsWith);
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
