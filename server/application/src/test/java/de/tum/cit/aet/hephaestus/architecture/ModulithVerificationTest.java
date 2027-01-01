package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ImportOption;
import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;
import org.springframework.modulith.core.ApplicationModuleDependency;
import org.springframework.modulith.core.ApplicationModules;

@Tag("architecture")
class ModulithVerificationTest {

    // Vendor DTO architecture tests guard generated transport models separately from application modules. They stay
    // out of the import itself: Modulith ignores classes through a view of its import, which would keep every
    // generated class in the one architecture JVM.
    private static final List<String> VENDOR_MODELS = List.of(
            "/work/integrations/github/graphql/model/",
            "/work/integrations/gitlab/graphql/model/",
            "/connections/integrations/outline/client/model/");

    private static final ApplicationModules MODULES = ApplicationModules.of(
            Application.class,
            location -> ImportOption.Predefined.DO_NOT_INCLUDE_TESTS.includes(location)
                    && VENDOR_MODELS.stream().noneMatch(location::contains));

    /** Modulith reads every class of a module again for each question about its dependencies. */
    private static final Map<String, List<ApplicationModuleDependency>> DEPENDENCIES = new ConcurrentHashMap<>();

    /** What verification found: the most expensive reading, and two test classes check it. */
    private static final class Verdict {
        private static final Set<HiddenType> HIDDEN = hiddenTypes();
        private static final List<String> VIOLATIONS =
                MODULES.detectViolations().getMessages();
    }

    @Test
    void modulesAreCycleFreeAndRespectNamedInterfaces() {
        verify();
    }

    @Test
    void shouldExposeSlackContractsWithoutPublishingTheConnectionStore() {
        var connections = MODULES.getModuleByName("connections").orElseThrow();
        assertThat(connections.isExposed(MessageTeams.class)).isTrue();
        assertThat(connections.isExposed(MessageHistory.class)).isTrue();
        assertThat(connections.isExposed(MessageRequests.class)).isTrue();
        assertThat(connections.isExposed(SlackCalls.class)).isTrue();
        assertThat(connections.isExposed(SlackGrants.class)).isFalse();
        assertThat(connections.isExposed(SlackBotTokenRevocationService.class)).isFalse();
        assertThat(connections.isExposed(SlackOAuthClient.class)).isFalse();
        // Modulith follows public constructors. Exposing a service can hide its callers from the debt report.
        assertThat(connections.isExposed(ConnectionService.class)).isFalse();
        assertThat(connections.isExposed(Connection.class)).isFalse();
        assertThat(connections.isExposed(ConnectionRepository.class)).isFalse();
    }

    static void verify() {
        var hidden = Verdict.HIDDEN;
        var exceptions = LegacyBoundaryBaseline.listed("foreign-uses");
        var listed = hidden.stream()
                .filter(use -> exceptions.contains(use.line()))
                .map(HiddenType::message)
                .collect(Collectors.toSet());
        assertThat(Verdict.VIOLATIONS)
                .as("Only a type in foreign-uses.txt may stay outside the interfaces of its closed module")
                .allMatch(message -> listed.contains(message.lines().findFirst().orElse("")));
    }

    static Set<String> hiddenUses() {
        return Verdict.HIDDEN.stream().map(HiddenType::line).collect(Collectors.toSet());
    }

    /** A use of a type that its closed module does not expose. */
    private record HiddenType(String module, String target, String owner) {
        String line() {
            return module + " -> " + target;
        }

        String message() {
            return "Module '%s' depends on non-exposed type %s within module '%s'!".formatted(module, target, owner);
        }
    }

    /**
     * Modulith also reports what a class inherits from an interface of the other module, with that interface as the
     * source. Only the dependency from the module itself identifies the caller.
     */
    private static Set<HiddenType> hiddenTypes() {
        var hidden = new HashSet<HiddenType>();
        for (var module : MODULES) {
            String name = module.getIdentifier().toString();
            dependencies(name)
                    .filter(dependency -> !dependency.getTargetModule().isOpen()
                            && !dependency.getTargetModule().isExposed(dependency.getTargetType()))
                    .filter(dependency -> module.contains(dependency.getSourceType()))
                    .forEach(dependency -> hidden.add(new HiddenType(
                            name,
                            dependency.getTargetType().getName(),
                            dependency.getTargetModule().getIdentifier().toString())));
        }
        return hidden;
    }

    /**
     * Verification refuses a code dependency that a module does not declare. This rule refuses the declaration itself
     * when it points up the layers of the mentoring modules.
     */
    @Test
    void shouldDeclareNoDependencyUpTheMentoringLayers() {
        assertThat(layerViolations(declaredDependencies())).isEmpty();
    }

    /**
     * {@code ConnectionsStartsAloneIntegrationTest} starts the declared modules, so only this rule finds a declared one
     * whose beans neither Connections nor a module below it needs any more. A module that is used for its types alone
     * is such a module.
     */
    @Test
    void shouldDeclareForConnectionsOnlyModulesWhoseBeansAreNeeded() {
        var declared = declaredDependencies();

        assertThat(withAllBelow(
                        "connections",
                        module -> Objects.requireNonNull(declared.get(module)).stream()
                                .map(ModulithVerificationTest::moduleOf)))
                .isEqualTo(withAllBelow(
                        "connections",
                        module -> MODULES.getModuleByName(module)
                                .orElseThrow()
                                .getBootstrapDependencies(MODULES)
                                .map(needed -> needed.getIdentifier().toString())));
    }

    private static Set<String> withAllBelow(String module, Function<String, Stream<String>> below) {
        var found = new HashSet<String>();
        var next = new ArrayDeque<>(List.of(module));
        while (!next.isEmpty()) {
            String name = next.remove();
            if (found.add(name)) below.apply(name).forEach(next::add);
        }
        return found;
    }

    /** A layer that names no module would leave every rule that reads the layers with nothing to check. */
    @Test
    void shouldNameOnlyModulesThatExistAsMentoringLayers() {
        var modules = declaredDependencies().keySet();
        assertThat(missing(MentoringModules.LAYERS, modules)).isEmpty();
        assertThat(missing(List.of(MentoringModules.INSTANCE), modules)).isEmpty();
        assertThat(missing(List.of("operations"), Set.of("mentoring")))
                .as("a renamed module is reported")
                .containsExactly("operations");
    }

    private static List<String> missing(Collection<String> names, Set<String> modules) {
        return names.stream().filter(name -> !modules.contains(name)).sorted().toList();
    }

    @Test
    void shouldRefuseADependencyOfAnOwnerBelowTheMentorOnIt() {
        assertThat(layerViolations(Map.of(
                        "connections",
                        List.of("mentoring::spi"),
                        "work",
                        List.of("mentoring::spi"),
                        "mentoring",
                        List.of("work"))))
                .containsExactlyInAnyOrder("connections -> mentoring::spi", "work -> mentoring::spi");
    }

    @Test
    void shouldRefuseADependencyOfPracticesOnMentoring() {
        assertThat(layerViolations(Map.of("practices", List.of("platform", "mentoring::spi"))))
                .containsExactly("practices -> mentoring::spi");
        assertThat(layerViolations(Map.of("mentoring", List.of("ai::spi", "reviews::spi"))))
                .isEmpty();
    }

    @Test
    void shouldLetInstanceDependOnTheMentorAndRefuseTheReverse() {
        assertThat(layerViolations(Map.of(
                        "mentoring",
                        List.of("platform", "operations::spi"),
                        "operations",
                        List.of("mentoring::contract"))))
                .containsExactly("mentoring -> operations::spi");
        assertThat(layerViolations(Map.of("mentoring", List.of("ai::spi"), "ai", List.of("mentoring::spi"))))
                .containsExactly("ai -> mentoring::spi");
    }

    static ApplicationModules applicationModules() {
        return MODULES;
    }

    static Stream<ApplicationModuleDependency> dependencies(String module) {
        return DEPENDENCIES
                .computeIfAbsent(
                        module,
                        name -> MODULES.getModuleByName(name).orElseThrow().getDirectDependencies(MODULES).stream()
                                .toList())
                .stream();
    }

    /** Each module's declared dependencies, as {@code module} or {@code module::interface}. */
    private static Map<String, List<String>> declaredDependencies() {
        Map<String, List<String>> declared = new TreeMap<>();
        for (var module : MODULES) {
            declared.put(
                    module.getIdentifier().toString(),
                    module.getBasePackage()
                            .getAnnotation(ApplicationModule.class)
                            .map(declaration -> List.of(declaration.allowedDependencies()))
                            .orElse(List.of()));
        }
        return declared;
    }

    /** The module that a declared dependency names: {@code mentor::spi} names {@code mentor}. */
    private static String moduleOf(String dependency) {
        int named = dependency.indexOf("::");
        return named < 0 ? dependency : dependency.substring(0, named);
    }

    private static List<String> layerViolations(Map<String, List<String>> declared) {
        var violations = new ArrayList<String>();
        declared.forEach((module, dependencies) -> dependencies.stream()
                .filter(dependency -> !MentoringModules.mayDependOn(module, moduleOf(dependency)))
                .forEach(dependency -> violations.add(module + " -> " + dependency)));
        return violations;
    }
}
