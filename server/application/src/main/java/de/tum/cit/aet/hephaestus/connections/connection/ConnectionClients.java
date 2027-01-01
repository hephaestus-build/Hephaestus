package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import java.util.function.Function;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connection", propagate = false)
public interface ConnectionClients {
    ConnectionClient open(Receiver receiver);

    default ConnectionClient open(Principal owner) {
        var client = open(new Receiver(owner.workspace(), owner.connection()));
        if (!owner.equals(client.principal())) throw new SecurityException("The connection principal changed");
        return client;
    }

    <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections);
}
