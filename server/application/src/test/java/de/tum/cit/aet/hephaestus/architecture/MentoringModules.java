package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import java.util.List;
import java.util.Set;

/**
 * The domain modules of the Mentor, lowest first (ADR 0138). Each may depend on the ones before it. ADR 0138 planned
 * {@code learning} and {@code mentoring}; the Mentor's records, threads, contact policy and check-ins landed in one
 * {@code mentor} module. {@link ModulithVerificationTest} fails when a name here is not a module, so a rename cannot
 * empty the rules that read this list.
 *
 * <p>Only the runtime, the notification transports and the provider adapters sit above them. An adapter calls the
 * Mentor's ports, and the Mentor never names an adapter (ADR 0095). No other module may depend on them.
 */
final class MentoringModules {
    static final List<String> LAYERS = List.of("relationship", "mentor");

    /** The packages of the modules, as ArchUnit package patterns. */
    static final String[] PACKAGES =
            LAYERS.stream().map(module -> BASE_PACKAGE + "." + module + "..").toArray(String[]::new);

    private static final Set<String> ABOVE = Set.of("agent", "notification");

    /** The neutral integration kernel. Every other {@code integration.*} module is a provider adapter. */
    private static final String INTEGRATION_KERNEL = "integration.core";

    private MentoringModules() {}

    static boolean contains(String module) {
        return LAYERS.contains(module);
    }

    /** Whether a package belongs to a mentoring module. */
    static boolean holds(String packageName) {
        return LAYERS.stream()
                .map(module -> BASE_PACKAGE + "." + module)
                .anyMatch(root -> packageName.equals(root) || packageName.startsWith(root + "."));
    }

    /** Whether an edge between two modules touches a mentoring module, where the rules of ADR 0138 apply in full. */
    static boolean touches(String source, String target) {
        return contains(source) || contains(target);
    }

    /**
     * Whether {@code source} may depend on {@code target} by the layer order. A mentoring target is constrained, and a
     * mentoring module never depends on the runtime that hosts its runs or on a provider adapter.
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
