package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSyncStart;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Hands the start of a workspace to the sync of the tool that it is connected to. */
@Component
class WorkspaceSyncStarter implements WorkspaceSyncStart {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceSyncStarter.class);

    private final ActiveConnections sources;
    private final Map<IntegrationKind, WorkspaceDataSyncTrigger> triggers;

    WorkspaceSyncStarter(ActiveConnections sources, List<WorkspaceDataSyncTrigger> triggers) {
        this.sources = sources;
        this.triggers = triggers.stream()
                .collect(Collectors.toUnmodifiableMap(WorkspaceDataSyncTrigger::kind, Function.identity()));
    }

    @Override
    public boolean hasSource(long workspaceId) {
        return sources.findActive(workspaceId)
                .filter(source -> !source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .isPresent();
    }

    @Override
    public void start(WorkspaceContext workspace, boolean fullSync) {
        WorkspaceContextHolder.setContext(workspace);
        try {
            var source = sources.findActive(workspace.id()).orElse(null);
            if (source == null) {
                log.info("Skipped sync: reason=noActiveSource, workspaceId={}", workspace.id());
                return;
            }
            // The log lines of the sync name the installation.
            WorkspaceContextHolder.setContext(new WorkspaceContext(
                    workspace.id(),
                    workspace.slug(),
                    workspace.displayName(),
                    workspace.accountType(),
                    InstallationFacts.installationOf(source).orElse(null),
                    workspace.roles()));
            if (!hasNeededToken(workspace.id(), source)) return;
            var trigger = triggers.get(source.kind());
            if (trigger == null) {
                log.debug(
                        "Skipped sync: reason=noTriggerForKind, workspaceId={}, kind={}",
                        workspace.id(),
                        source.kind());
                return;
            }
            trigger.syncOnStartup(workspace.id(), fullSync);
            log.info("Completed monitoring: workspaceId={}", workspace.id());
        } catch (Exception e) {
            log.error(
                    "Failed monitoring: workspaceId={}, errorType={}",
                    workspace.id(),
                    e.getClass().getName(),
                    e);
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    /** An app installation gets its tokens on demand and stores none. */
    private boolean hasNeededToken(long workspaceId, ActiveConnection source) {
        if (source.authMode() != AuthMode.ACCESS_TOKEN) return true;
        try {
            if (sources.hasToken(workspaceId, source.kind())) return true;
            log.info(
                    "Skipped workspace activation: reason=patModeWithoutToken, workspaceId={}, kind={}",
                    workspaceId,
                    source.kind());
        } catch (CredentialUnreadableException e) {
            log.error(
                    "Skipped workspace activation: reason=credentialUnreadable, workspaceId={}, connectionId={}, kind={}",
                    workspaceId,
                    e.connectionId(),
                    e.kind());
        }
        return false;
    }
}
