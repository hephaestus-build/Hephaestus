package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.core.LoggingUtils;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;

/** ADR 0099 makes every dependency visible in the owning module's declaration. */
@Tag("architecture")
class ModuleDeclarationTest {
    /** The open modules (ADR 0095, ADR 0188). The debt gate refuses a new name in {@code open-modules.txt}. */
    private static final Set<String> OPEN = LegacyBoundaryBaseline.listed("open-modules");

    @Test
    void shouldDeclareEveryModuleAndItsAllowedDependencies() {
        for (var module : ModulithVerificationTest.applicationModules()) {
            var declaration = module.getBasePackage().getAnnotation(ApplicationModule.class);
            assertThat(declaration)
                    .as("Module %s must declare @ApplicationModule", module.getIdentifier())
                    .isPresent();
            assertThat(declaration.orElseThrow().allowedDependencies())
                    .as("Module %s must list its interfaces explicitly; an empty list is valid", module.getIdentifier())
                    .doesNotContain(ApplicationModule.OPEN_TOKEN)
                    .doesNotHaveDuplicates()
                    .allSatisfy(dependency -> assertThat(dependency).doesNotContain("*"));
        }
    }

    @Test
    void shouldExposeOnlyTheSharedLoggingPrimitiveThroughCoreLogging() {
        var core = ModulithVerificationTest.applicationModules()
                .getModuleByName("core")
                .orElseThrow();
        var logging = core.getNamedInterfaces().getByName("logging").orElseThrow();
        assertThat(logging).extracting(JavaClass::getName).containsExactly(LoggingUtils.class.getName());
    }

    /** Only the start-up bootstrap makes a provenance key, so no module outside core may reach the key material. */
    @Test
    void shouldKeepTheProvenanceKeysOutOfTheProvenanceInterface() {
        var core = ModulithVerificationTest.applicationModules()
                .getModuleByName("core")
                .orElseThrow();
        var provenance = core.getNamedInterfaces().getByName("provenance").orElseThrow();
        String keys = "de.tum.cit.aet.hephaestus.core.provenance.";
        assertThat(provenance)
                .extracting(JavaClass::getName)
                .doesNotContain(
                        keys + "ProvenanceKeys",
                        keys + "ProvenanceSigningKey",
                        keys + "ProvenanceSigningKeyRepository",
                        keys + "ProvenanceStartupConfiguration");
    }

    @Test
    void shouldKeepOnlyTheListedModulesOpen() {
        var open = ModulithVerificationTest.applicationModules().stream()
                .filter(module -> module.isOpen())
                .map(module -> module.getIdentifier().toString())
                .toList();
        LegacyBoundaryBaseline.assertMatches(
                "open-modules", open, "Keep a module closed, and remove the line of one that you closed");
    }

    /** Each owner must close a cycle that the other open modules leave, or its name no longer belongs in the list. */
    @Test
    void shouldKeepAnOwnerOpenOnlyWhileItClosesACycle() {
        var graph = dependencyGraph();
        // ADR 0095 keeps the integration modules open. A vertical is open only because of a cycle.
        assertThat(OPEN.stream().filter(module -> !module.startsWith("integration.")))
                .allSatisfy(owner -> assertThat(reachesItself(owner, graph, module -> !OPEN.contains(module)))
                        .as("%s closes no cycle. Close the module and remove its line", owner)
                        .isTrue());
    }

    /** Verification passes over a cycle that contains an open module, so a closed module could join one unnoticed. */
    @Test
    void shouldLetNoOtherClosedModuleJoinACycle() {
        var graph = dependencyGraph();
        LegacyBoundaryBaseline.assertMatches(
                "moved-cycle-modules",
                graph.keySet().stream()
                        .filter(module -> !OPEN.contains(module))
                        .filter(module -> reachesItself(module, graph, through -> true))
                        .toList(),
                "Remove the dependency that adds a closed module to a cycle, and the line of a module that left it");
    }

    @Test
    void shouldReportAnOwnerWithoutACycle() {
        var graph = Map.of("a", Set.of("b"), "b", Set.of("a", "c"), "c", Set.<String>of());
        assertThat(reachesItself("a", graph, module -> true)).isTrue();
        assertThat(reachesItself("a", graph, module -> !module.equals("b"))).isFalse();
        assertThat(reachesItself("c", graph, module -> true)).isFalse();
    }

    private static Map<String, Set<String>> dependencyGraph() {
        var graph = new HashMap<String, Set<String>>();
        for (var module : ModulithVerificationTest.applicationModules()) {
            String source = module.getIdentifier().toString();
            graph.put(
                    source,
                    ModulithVerificationTest.dependencies(source)
                            .map(dependency ->
                                    dependency.getTargetModule().getIdentifier().toString())
                            .filter(target -> !target.equals(source))
                            .collect(Collectors.toSet()));
        }
        return graph;
    }

    private static boolean reachesItself(String owner, Map<String, Set<String>> graph, Predicate<String> passable) {
        var seen = new HashSet<String>();
        var next = new ArrayDeque<>(graph.getOrDefault(owner, Set.of()));
        while (!next.isEmpty()) {
            String module = next.pop();
            if (module.equals(owner)) return true;
            if (passable.test(module) && seen.add(module)) next.addAll(graph.getOrDefault(module, Set.of()));
        }
        return false;
    }
}
