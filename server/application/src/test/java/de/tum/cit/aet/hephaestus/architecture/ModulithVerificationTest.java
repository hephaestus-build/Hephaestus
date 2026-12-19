package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import de.tum.cit.aet.hephaestus.Application;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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
            "/integration/scm/github/graphql/model/",
            "/integration/scm/gitlab/graphql/model/",
            "/integration/outline/client/model/");

    private static final ApplicationModules MODULES = ApplicationModules.of(
            Application.class,
            location -> ImportOption.Predefined.DO_NOT_INCLUDE_TESTS.includes(location)
                    && VENDOR_MODELS.stream().noneMatch(location::contains));

    @Test
    void modulesAreCycleFreeAndRespectNamedInterfaces() {
        verify();
    }

    static void verify() {
        var hidden = hiddenTypes();
        LegacyBoundaryBaseline.assertMatches(
                "hidden-types", hidden.stream().map(HiddenType::line).collect(Collectors.toSet()));
        var listed = hidden.stream().map(HiddenType::message).collect(Collectors.toSet());
        assertThat(MODULES.detectViolations().getMessages())
                .as("Only a type in hidden-types.txt may stay outside the interfaces of its closed module")
                .allMatch(message -> listed.contains(message.lines().findFirst().orElse("")));
    }

    /** A use of a type that its closed module does not expose. */
    private record HiddenType(String module, String line, String target, String owner) {

        String message() {
            return "Module '%s' depends on non-exposed type %s within module '%s'!".formatted(module, target, owner);
        }
    }

    /**
     * Modulith also reports what a class inherits from an interface of the other module, with that interface as the
     * source. The inheriting class has its own line.
     */
    private static Set<HiddenType> hiddenTypes() {
        var hidden = new HashSet<HiddenType>();
        for (var module : MODULES) {
            String name = module.getIdentifier().toString();
            dependencies(name)
                    .filter(dependency -> module.contains(dependency.getSourceType()))
                    .filter(dependency -> !dependency.getTargetModule().isOpen()
                            && !dependency.getTargetModule().isExposed(dependency.getTargetType()))
                    .forEach(dependency -> hidden.add(new HiddenType(
                            name,
                            LegacyBoundaryBaseline.counted(dependency.getSourceType(), dependency.getTargetType()),
                            dependency.getTargetType().getName(),
                            dependency.getTargetModule().getIdentifier().toString())));
        }
        return hidden;
    }

    /**
     * An open module exposes every type, so verification reports no use of its internal types. ADR 0095 keeps the
     * integration modules open, and the ArchUnit rules hold their boundary.
     */
    @Test
    void shouldListEveryUseOfAnInternalTypeOfAnOpenVertical() {
        var uses = new TreeSet<String>();
        for (var module : MODULES) {
            dependencies(module.getIdentifier().toString())
                    .filter(dependency -> module.contains(dependency.getSourceType()))
                    .filter(dependency ->
                            isInternalToAnOpenVertical(dependency.getTargetModule(), dependency.getTargetType()))
                    .forEach(dependency -> uses.add(
                            LegacyBoundaryBaseline.counted(dependency.getSourceType(), dependency.getTargetType())));
        }
        LegacyBoundaryBaseline.assertMatches("moved-internal-uses", uses);
    }

    private static boolean isInternalToAnOpenVertical(
            org.springframework.modulith.core.ApplicationModule module, JavaClass type) {
        return module.isOpen()
                && !module.getIdentifier().toString().startsWith("integration.")
                && !type.getPackageName().equals(module.getBasePackage().getName())
                && module.getNamedInterfaces().stream().noneMatch(named -> !named.isUnnamed() && named.contains(type));
    }

    /**
     * Verification refuses a code dependency that a module does not declare. This rule refuses the declaration itself
     * when it points up the layers of the mentoring modules.
     */
    @Test
    void shouldDeclareNoDependencyUpTheMentoringLayers() {
        var declared = declaredDependencies();
        declared.keySet().removeIf(module -> MentoringModules.CLOSING.contains(module) && isOpen(module));
        assertThat(layerViolations(declared)).isEmpty();
    }

    /** A layer that names no module would leave every rule that reads the layers with nothing to check. */
    @Test
    void shouldNameOnlyModulesThatExistAsMentoringLayers() {
        var modules = declaredDependencies().keySet();
        assertThat(missing(MentoringModules.LAYERS, modules)).isEmpty();
        assertThat(missing(MentoringModules.ABOVE, modules)).isEmpty();
        assertThat(MentoringModules.CLOSING).allMatch(ModulithVerificationTest::isOpen);
        assertThat(missing(MentoringModules.ABOVE, Set.of("mentor")))
                .as("a renamed module is reported")
                .containsExactly("operations");
    }

    private static List<String> missing(Collection<String> names, Set<String> modules) {
        return names.stream().filter(name -> !modules.contains(name)).sorted().toList();
    }

    @Test
    void shouldListEveryClassThatStillDependsOnTheMentorFromAnOpenModule() {
        var callers = new TreeSet<String>();
        for (String module : MentoringModules.CLOSING) {
            var caller = MODULES.getModuleByName(module).orElseThrow();
            dependencies(module)
                    .filter(dependency -> caller.contains(dependency.getSourceType()))
                    .filter(dependency -> MentoringModules.contains(
                            dependency.getTargetModule().getIdentifier().toString()))
                    .forEach(dependency -> callers.add(
                            LegacyBoundaryBaseline.counted(dependency.getSourceType(), dependency.getTargetType())));
        }
        LegacyBoundaryBaseline.assertMatches("mentor-callers", callers);
    }

    @Test
    void shouldLetAProviderAdapterButNotTheIntegrationKernelDependOnTheMentor() {
        assertThat(layerViolations(Map.of(
                        "integration.slack", List.of("mentor::spi"),
                        "integration.core", List.of("mentor::spi"),
                        "mentor", List.of("integration.core::items", "integration.slack"))))
                .containsExactlyInAnyOrder("integration.core -> mentor::spi", "mentor -> integration.slack");
    }

    @Test
    void shouldRefuseADependencyOfPracticesOnMentoring() {
        assertThat(layerViolations(Map.of("practices", List.of("core", "mentor::spi"))))
                .containsExactly("practices -> mentor::spi");
        assertThat(layerViolations(Map.of("mentor", List.of("agentruns::spi", "reviews::spi"))))
                .isEmpty();
    }

    @Test
    void shouldRefuseADependencyOfAMentoringModuleOnAModuleAboveIt() {
        assertThat(layerViolations(
                        Map.of("mentor", List.of("core", "operations::spi"), "operations", List.of("mentor::spi"))))
                .containsExactly("mentor -> operations::spi");
        // The test that checks the real declarations passes over AI Models only while it is open.
        assertThat(layerViolations(Map.of("mentor", List.of("aimodels::spi"), "aimodels", List.of("mentor::spi"))))
                .containsExactly("aimodels -> mentor::spi");
    }

    static ApplicationModules applicationModules() {
        return MODULES;
    }

    static boolean isOpen(String module) {
        return MODULES.getModuleByName(module).filter(found -> found.isOpen()).isPresent();
    }

    static Stream<ApplicationModuleDependency> dependencies(String module) {
        return MODULES.getModuleByName(module).orElseThrow().getDirectDependencies(MODULES).stream();
    }

    /** Each module's declared dependencies, as {@code module} or {@code module::interface}. */
    static Map<String, List<String>> declaredDependencies() {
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
    static String moduleOf(String dependency) {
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
