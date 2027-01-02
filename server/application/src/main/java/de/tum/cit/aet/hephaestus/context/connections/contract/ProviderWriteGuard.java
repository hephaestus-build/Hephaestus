package de.tum.cit.aet.hephaestus.context.connections.contract;

/** The writer's own answer to whether a provider write may run now. The client asks it before each write leaves. */
@FunctionalInterface
public interface ProviderWriteGuard {
    /** Throws if the write may not run. */
    void requireAllowed(String operation);
}
