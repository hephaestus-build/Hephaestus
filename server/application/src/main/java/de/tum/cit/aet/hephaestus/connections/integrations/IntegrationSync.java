package de.tum.cit.aet.hephaestus.connections.integrations;

import org.springframework.modulith.NamedInterface;

@FunctionalInterface
@NamedInterface(name = "spi", propagate = false)
public interface IntegrationSync<T, P> {
    void sync(SyncRun<T, P> run);
}
