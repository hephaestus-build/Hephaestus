package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;

public interface SyncSourceRequests {
    /**
     * Requests a read of a new or resumed source at once, or right after the job that runs now. Call after the commit of
     * the source. It never fails the caller. If the request is refused, the timer finds the source, or after a failed
     * job the next scheduled read does.
     */
    void sourceAdded(WorkspaceConnectionRef source);
}
