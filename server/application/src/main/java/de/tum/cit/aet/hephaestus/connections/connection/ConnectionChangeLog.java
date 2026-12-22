package de.tum.cit.aet.hephaestus.connections.connection;

import org.springframework.modulith.NamedInterface;

/** Records in a connection's history what an administrator changed beside the connection itself. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionChangeLog {
    /**
     * Joins the transaction that makes the change. A correlation ID names one entry of its event type for the
     * connection, so a new change needs a new ID.
     */
    void recordAdministrativeChange(
            long workspaceId,
            long connectionId,
            String eventType,
            long actorAccountId,
            String correlationId,
            String detail);
}
