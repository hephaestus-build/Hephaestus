package de.tum.cit.aet.hephaestus.architecture;

import java.util.Set;

/**
 * The GitHub and GitLab adapters share the SCM mirror (ADR 0095). Its entities and repositories belong to the family
 * kernel {@code integration.scm}, and each code-host adapter writes and reads them. This is the one edge from an
 * adapter into another module's persistence that the ownership rules allow.
 */
final class SharedMirror {
    private static final String FAMILY_KERNEL = "integration.scm";
    private static final Set<String> ADAPTERS = Set.of("integration.scm.github", "integration.scm.gitlab");

    private SharedMirror() {}

    /** Whether module {@code source} reaches the persistence of module {@code target} through the shared mirror. */
    static boolean allows(String source, String target) {
        return target.equals(FAMILY_KERNEL) && ADAPTERS.contains(source);
    }
}
