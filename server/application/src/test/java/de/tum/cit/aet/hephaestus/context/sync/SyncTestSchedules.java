package de.tum.cit.aet.hephaestus.context.sync;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** Jobs exercise the real connection lifecycle. These readers do not make network calls through the client. */
public record SyncTestSchedules(SyncConnections connections) implements ConnectionClients {
    public static SyncSchedules of(SyncConnections connections, Map<IntegrationKind, IntegrationSync<?, ?>> readers) {
        return new SyncSchedules(new SyncTestSchedules(connections), readers);
    }

    @Override
    public ConnectionClient open(Receiver receiver) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ConnectionClient openForRemoval(Receiver receiver) {
        throw new UnsupportedOperationException();
    }

    @Override
    public <T, P> SyncRun<T, P> sync(
            Receiver receiver,
            SyncRun.Pass pass,
            SyncExecutionHandle handle,
            Function<String, SyncRun.Coverage<T, P>> selections) {
        var source = connections
                .findForSync(receiver.workspaceId(), receiver.connectionId())
                .orElseThrow();
        var transport = mock(Transport.class);
        when(transport.principal())
                .thenReturn(new Principal(
                        source.workspaceId(),
                        source.connectionId(),
                        1L,
                        source.kind().path(),
                        Objects.requireNonNullElse(source.providerAccountId(), ""),
                        "owner"));
        return new SyncRun<>(
                new ConnectionClient(receiver, transport, Set.of()),
                new ConnectionVersion(source.generation(), 1),
                mock(SyncRun.Transactions.class),
                pass,
                handle,
                selections);
    }
}
