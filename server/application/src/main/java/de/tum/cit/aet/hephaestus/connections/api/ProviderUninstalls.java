package de.tum.cit.aet.hephaestus.connections.api;

/** Records that a provider ended a connection on its own side. The workspace keeps its data. */
public interface ProviderUninstalls {
    /**
     * Ends the connection that {@code ref} names. A connection that already ended stays as it is.
     *
     * @return whether this call ended an active connection; a repeated report did not
     */
    boolean record(IntegrationRef ref, String eventType, String correlationId, String detail);
}
