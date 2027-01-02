package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import java.util.function.Function;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connection", propagate = false)
public interface ConnectionClients {
    ConnectionClient open(Receiver receiver);

    default ConnectionClient open(Principal owner) {
        return owned(owner, open(new Receiver(owner.workspace(), owner.connection())));
    }

    /** Opens the connection also while an admin pauses it, only to take back what Hephaestus wrote through it. */
    ConnectionClient openForRemoval(Receiver receiver);

    default ConnectionClient openForRemoval(Principal owner) {
        return owned(owner, openForRemoval(new Receiver(owner.workspace(), owner.connection())));
    }

    private static ConnectionClient owned(Principal owner, ConnectionClient client) {
        if (!owner.equals(client.principal())) throw new SecurityException("The connection principal changed");
        return client;
    }

    <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections);
}
