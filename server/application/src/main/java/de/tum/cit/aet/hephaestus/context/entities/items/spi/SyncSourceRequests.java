package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;

public interface SyncSourceRequests {
    /** A repository can be added inside a transaction, before the next worker can see it. */
    record SourceAdded(long workspaceId, long connectionId, IntegrationKind kind) {}

    /**
     * Requests a read of a new or resumed source at once, or right after the job that runs now. Call after the commit of
     * the source. It never fails the caller. If the request is refused, the timer finds the source, or after a failed
     * job the next scheduled read does.
     */
    void sourceAdded(WorkspaceConnectionRef source);
}
