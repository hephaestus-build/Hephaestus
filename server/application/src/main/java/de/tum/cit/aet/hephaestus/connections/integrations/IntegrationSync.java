package de.tum.cit.aet.hephaestus.connections.integrations;

@FunctionalInterface
public interface IntegrationSync<T, P> {
    void sync(SyncRun<T, P> run);
}
