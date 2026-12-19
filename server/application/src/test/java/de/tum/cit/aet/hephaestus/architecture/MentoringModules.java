package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The module of the Mentor and the modules that may depend on it (ADR 0188). {@link ModulithVerificationTest} fails
 * when a name here is not a module, so a rename cannot empty the rules that read these lists.
 *
 * <p>Only the listed modules and the provider adapters sit above the Mentor. An adapter calls the Mentor's ports, and
 * the Mentor never names an adapter (ADR 0095). No other module may depend on it.
 */
final class MentoringModules {
    static final List<String> LAYERS = List.of("mentor");

    /**
     * The packages that the ten-owner move brought into the Mentor. The rules for the module edges and the rows cover
     * them. The rules for how the Mentor's own code logs, reads the clock, runs SQL and names results did not cover this
     * code before the move, so they pass over it until it leaves the Mentor or follows them. The list must become empty,
     * and the debt gate refuses a new name.
     */
    private static final Set<String> ARRIVED = LegacyBoundaryBaseline.listed("moved-mentor-packages");

    /** The Mentor's own code: every package of the modules that did not arrive with the move, so also a new one. */
    static final DescribedPredicate<JavaClass> CODE =
            DescribedPredicate.describe("mentoring classes", type -> holds(type.getPackageName()));

    static final Set<String> ABOVE = Set.of("operations");

    /**
     * Open modules that still depend on the Mentor. {@code mentor-callers.txt} lists each of their class pairs. A
     * module loses this exception when it closes.
     */
    static final Set<String> CLOSING = Set.of("agentruns", "aimodels", "reviews");

    /** The neutral integration kernel. Every other {@code integration.*} module is a provider adapter. */
    private static final String INTEGRATION_KERNEL = "integration.core";

    private MentoringModules() {}

    static boolean contains(String module) {
        return LAYERS.contains(module);
    }

    /** Whether a package holds the Mentor's own code. */
    static boolean holds(String packageName) {
        return within(packageName, LAYERS) && !within(packageName, ARRIVED);
    }

    private static boolean within(String packageName, Collection<String> roots) {
        return roots.stream()
                .map(root -> BASE_PACKAGE + "." + root)
                .anyMatch(root -> packageName.equals(root) || packageName.startsWith(root + "."));
    }

    /** The listed packages that hold no class of {@code packages}. */
    static Set<String> withoutCode(Set<String> listed, Set<String> packages) {
        return listed.stream()
                .filter(root -> packages.stream().noneMatch(name -> within(name, Set.of(root))))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** Whether an edge between two modules touches a mentoring module, where the rules of ADR 0138 apply in full. */
    static boolean touches(String source, String target) {
        return contains(source) || contains(target);
    }

    /**
     * Whether {@code source} may depend on {@code target} by the layer order. A mentoring target is constrained, and a
     * mentoring module never depends on a module above it or on a provider adapter.
     */
    static boolean mayDependOn(String source, String target) {
        if (contains(source) && above(target)) return false;
        if (!contains(target) || source.equals(target) || above(source)) return true;
        return contains(source) && LAYERS.indexOf(source) > LAYERS.indexOf(target);
    }

    private static boolean above(String module) {
        return ABOVE.contains(module) || (module.startsWith("integration.") && !module.equals(INTEGRATION_KERNEL));
    }
}
