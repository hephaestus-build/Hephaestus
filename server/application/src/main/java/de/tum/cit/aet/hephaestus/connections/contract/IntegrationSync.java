package de.tum.cit.aet.hephaestus.connections.contract;

@FunctionalInterface
public interface IntegrationSync<T, P> {
    void sync(SyncRun<T, P> run);
}
