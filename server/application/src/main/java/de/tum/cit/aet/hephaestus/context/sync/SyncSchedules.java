package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** The worker and the status page use the same installed sync jobs, including their declared families. */
@Component
@ConditionalOnServerRole
public record SyncSchedules(ConnectionClients clients, Map<IntegrationKind, IntegrationSync<?, ?>> runners) {
    public SyncSchedules {
        runners = Map.copyOf(runners);
    }

    @Autowired
    SyncSchedules(ConnectionClients clients, List<ConnectableTool> tools, List<Integration<?, ?, ?, ?>> integrations) {
        this(clients, installed(tools, integrations));
    }

    private static Map<IntegrationKind, IntegrationSync<?, ?>> installed(
            List<ConnectableTool> tools, List<Integration<?, ?, ?, ?>> integrations) {
        var declarations = integrations.stream().collect(Collectors.toMap(Integration::provider, Integration::sync));
        return tools.stream()
                .filter(ConnectableTool::turnedOn)
                .map(ConnectableTool::kind)
                .filter(kind -> declarations.containsKey(kind.path()))
                .collect(Collectors.toMap(kind -> kind, kind -> declarations.get(kind.path())));
    }

    <T, P> void start(
            IntegrationSync<T, P> runner,
            WorkspaceConnectionRef source,
            long generation,
            SyncRun.Pass pass,
            SyncExecutionHandle handle) {
        if (handle.stopsHere()) return;
        if (pass == SyncRun.Pass.BACKFILL && !runner.supportsBackfill())
            throw new IllegalStateException("Backfill is unavailable");
        var receiver = new Receiver(source.workspaceId(), source.connectionId());
        SyncRun<T, P> run = clients.sync(receiver, pass, handle, family -> runner.coverage(receiver, family));
        var principal = run.client().principal();
        if (!receiver.equals(run.receiver())
                || !source.kind().path().equals(principal.integration())
                || run.version().lifecycle() != generation
                || (source.providerAccountId() != null
                        && !source.providerAccountId().equals(principal.team())))
            throw new SecurityException("The selected sync connection changed");
        runner.sync(run);
    }
}
