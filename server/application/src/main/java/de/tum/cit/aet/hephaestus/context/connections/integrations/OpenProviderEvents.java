package de.tum.cit.aet.hephaestus.context.connections.integrations;

/** The part of a disconnect that the event inbox owns. */
public interface OpenProviderEvents {
    /** Ends queued, leased and failed events in the source transaction. Their delivery keys stay until retention. */
    void endForDisconnect(long workspaceId, String provider, long connectionId);
}
