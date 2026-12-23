package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import java.util.List;

/** Which connections may receive an event of a provider. */
public interface ConnectionLookup {
    /**
     * Compares the sender of the event with the connections. It answers in the transaction of the caller and locks each
     * connection that it compares, in the order of their ids. A disconnect or a pause of a connection in the answer
     * therefore waits until the caller has stored the event, and one that committed first leaves the connection out.
     */
    Recipients recipients(IntegrationKind kind, VerifiedEvent event);

    sealed interface Recipients {
        /** The event is about an installation of the tool. No workspace receives it, and it is stored once. */
        record Installation(String serverUrl) implements Recipients {}

        /**
         * @param refusals why a connection, or the event as a whole, was left out. Each is a fixed word for the log and
         *     the metric.
         */
        record Connections(List<ActiveConnection> active, List<String> refusals) implements Recipients {}
    }

    /**
     * An active connection, locked until the transaction of the caller ends.
     *
     * @param serverUrl the server that sent the event, as the identities of the tool name it. The erasure of a person
     *     finds the events of a server by this value, also after the connection is gone.
     * @param lifecycleGeneration changes when the connection ends and starts again
     */
    record ActiveConnection(long workspaceId, long id, String serverUrl, long lifecycleGeneration) {}
}
