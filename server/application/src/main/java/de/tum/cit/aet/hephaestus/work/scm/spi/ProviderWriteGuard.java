package de.tum.cit.aet.hephaestus.work.scm.spi;

/** The writer's own answer to whether a provider write may run now. Work asks it before every HTTP attempt. */
@FunctionalInterface
public interface ProviderWriteGuard {
    /** Throws if the write may not run. */
    void requireAllowed(String operation);
}
