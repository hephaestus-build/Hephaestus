package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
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
    void shouldExposeOnlyTheSharedLoggingPrimitivesThroughPlatformLogging() {
        var platform = ModulithVerificationTest.applicationModules()
                .getModuleByName("platform")
                .orElseThrow();
        var logging = platform.getNamedInterfaces().getByName("logging").orElseThrow();
        assertThat(logging)
                .extracting(JavaClass::getName)
                .containsExactly(LoggingUtils.class.getName(), StructuredLogKeys.class.getName());
    }

    /** Only the start-up bootstrap makes a provenance key, so no other module may reach the key material. */
    @Test
    void shouldKeepTheProvenanceKeysOutOfTheProvenanceInterface() {
        var mentor = ModulithVerificationTest.applicationModules()
                .getModuleByName("mentor")
                .orElseThrow();
        var provenance = mentor.getNamedInterfaces().getByName("provenance").orElseThrow();
        String keys = "de.tum.cit.aet.hephaestus.mentor.provenance.";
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

    /** Verification passes over a cycle that contains an open module, so a closed module could join one unnoticed. */
    @Test
    void shouldLetNoOtherClosedModuleJoinACycle() {
        var graph = dependencyGraph();
        LegacyBoundaryBaseline.assertMatches(
                "moved-cycle-modules",
                graph.keySet().stream()
                        .filter(module -> !OPEN.contains(module))
                        .filter(module -> reachesItself(module, graph))
                        .toList(),
                "Remove the dependency that adds a closed module to a cycle, and the line of a module that left it");
    }

    @Test
    void shouldDistinguishModulesInACycleFromThoseOutsideIt() {
        var graph = Map.of("a", Set.of("b"), "b", Set.of("a", "c"), "c", Set.<String>of());
        assertThat(reachesItself("a", graph)).isTrue();
        assertThat(reachesItself("c", graph)).isFalse();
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

    private static boolean reachesItself(String owner, Map<String, Set<String>> graph) {
        var seen = new HashSet<String>();
        var next = new ArrayDeque<>(graph.getOrDefault(owner, Set.of()));
        while (!next.isEmpty()) {
            String module = next.pop();
            if (module.equals(owner)) return true;
            if (seen.add(module)) next.addAll(graph.getOrDefault(module, Set.of()));
        }
        return false;
    }
}
