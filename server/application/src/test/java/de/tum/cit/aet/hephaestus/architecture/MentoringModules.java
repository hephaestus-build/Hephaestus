package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The module of the Mentor, which only Instance may depend on (ADR 0198). {@link ModulithVerificationTest}
 * fails when a name here is not a module, so a rename cannot empty the rules that read this list.
 */
final class MentoringModules {
    static final List<String> LAYERS = List.of("mentoring");

    /** Instance, the highest module: it asks the Mentor for its figures, and the Mentor asks it nothing. */
    static final String INSTANCE = "operations";

    /**
     * The packages and classes that the moves brought into the Mentor. The rules for the module edges and the rows cover
     * them. The rules for how the Mentor's own code logs, reads the clock, runs SQL and names results did not cover this
     * code before the move, so they pass over it until it leaves the Mentor or follows them. The list must become empty,
     * and the debt gate refuses a new name.
     */
    private static final Set<String> ARRIVED = LegacyBoundaryBaseline.listed("moved-mentoring-packages");

    /**
     * The package of the Mentor's adapters of the privacy SPI of Accounts. They export and erase a person's rows with
     * the JDBC stores and the names of that SPI, as they did before the moves. So the rules for the Mentor's own code
     * pass over the package by this role, except the rules for its telemetry. {@link MentorPrivacyArchitectureTest}
     * admits only these adapters and their helpers to the package, and lets no other class call into it.
     */
    static final String PRIVACY = "mentoring.adapter.privacy";

    /**
     * The tool folders that the rules for the Mentor's own code pass over, because they arrived with the moves. Do not add
     * one: the rules cover a new tool folder from its first day.
     */
    static final Set<String> INTEGRATIONS = Set.of(
            "mentoring.integrations.github",
            "mentoring.integrations.gitlab",
            "mentoring.integrations.outline",
            "mentoring.integrations.slack");

    static final DescribedPredicate<JavaClass> PERSON_DATA_ADAPTER =
            resideInAPackage(BASE_PACKAGE + "." + PRIVACY + "..");

    /**
     * The Mentor's own code: every package of the modules that did not arrive with the move, so also a new one, without
     * the adapters of the privacy SPI and the tool folders of {@link #INTEGRATIONS}.
     */
    static final DescribedPredicate<JavaClass> CODE =
            DescribedPredicate.describe("mentoring classes", type -> holds(type.getName()));

    private MentoringModules() {}

    private static boolean contains(String module) {
        return LAYERS.contains(module);
    }

    /** Whether a package holds the Mentor's own code, or a class belongs to it. */
    static boolean holds(String name) {
        return within(name, LAYERS)
                && !within(name, ARRIVED)
                && !within(name, Set.of(PRIVACY))
                && !within(name, INTEGRATIONS);
    }

    private static boolean within(String name, Collection<String> roots) {
        return roots.stream()
                .map(root -> BASE_PACKAGE + "." + root)
                .anyMatch(root -> name.equals(root) || name.startsWith(root + ".") || name.startsWith(root + "$"));
    }

    /** The listed packages and classes that hold none of {@code classes}. */
    static Set<String> withoutCode(Set<String> listed, Set<String> classes) {
        return listed.stream()
                .filter(root -> classes.stream().noneMatch(name -> within(name, Set.of(root))))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** Whether an edge between two modules touches a mentoring module, where the rules of ADR 0138 apply in full. */
    static boolean touches(String source, String target) {
        return contains(source) || contains(target);
    }

    /** Whether {@code source} may depend on {@code target} by the layer order. Only the Mentor and Instance are constrained. */
    static boolean mayDependOn(String source, String target) {
        if (contains(source) && target.equals(INSTANCE)) return false;
        if (!contains(target) || source.equals(target) || source.equals(INSTANCE)) return true;
        return contains(source) && LAYERS.indexOf(source) > LAYERS.indexOf(target);
    }
}
