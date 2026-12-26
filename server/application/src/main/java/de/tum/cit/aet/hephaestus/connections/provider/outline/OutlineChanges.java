package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import tools.jackson.databind.JsonNode;

/** Work applies a change only after the adapter checks the subscription and its route. */
public interface OutlineChanges {
    void refresh(DocumentGrant grant, JsonNode body, EventAttempt attempt);

    /** A dated deletion needs no key, even when the workspace is suspended. */
    void delete(WorkspaceConnectionRef source, OutlineDeletion deletion, EventAttempt attempt);
}
