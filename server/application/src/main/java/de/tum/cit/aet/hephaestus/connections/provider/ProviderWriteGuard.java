package de.tum.cit.aet.hephaestus.connections.provider;

import org.springframework.modulith.NamedInterface;

/** The writer's own answer to whether a provider write may run now. The client asks it before each write leaves. */
@NamedInterface(name = "provider", propagate = false)
@FunctionalInterface
public interface ProviderWriteGuard {
    /** Throws if the write may not run. */
    void requireAllowed(String operation);
}
