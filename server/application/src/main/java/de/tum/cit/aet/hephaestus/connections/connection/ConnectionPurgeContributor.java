package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

@Component
public class ConnectionPurgeContributor implements WorkspacePurgeContributor {

    static final int PURGE_ORDER = -300;

    private static final Logger log = LoggerFactory.getLogger(ConnectionPurgeContributor.class);

    private final ConnectionRepository connectionRepository;
    private final ConnectionAuditRepository audits;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionErasures erasures;
    private final ObjectProvider<ConnectionProviderResourceCleanup> connectionProviderResourceCleanup;
    private final ConnectionStrategies strategies;
    private final IntegrationCatalog tools;

    public ConnectionPurgeContributor(
            ConnectionRepository connectionRepository,
            ConnectionAuditRepository audits,
            ConnectionLifecycle connectionLifecycle,
            ConnectionErasures erasures,
            ObjectProvider<ConnectionProviderResourceCleanup> connectionProviderResourceCleanup,
            ConnectionStrategies strategies,
            IntegrationCatalog tools) {
        this.connectionRepository = connectionRepository;
        this.audits = audits;
        this.connectionLifecycle = connectionLifecycle;
        this.erasures = erasures;
        this.connectionProviderResourceCleanup = connectionProviderResourceCleanup;
        this.strategies = strategies;
        this.tools = tools;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        List<Connection> connections =
                connectionRepository.findByWorkspaceIdAndKindIn(workspaceId, tools.readableKinds());
        // A pending removal is removed first: a failure then blocks the purge before anything else changes.
        connections.stream()
                .filter(c -> c.getState() == ConnectionState.DISCONNECTED
                        && c.getProviderResourceCleanupRequestedAt() != null)
                .forEach(this::removePending);
        for (Connection c : connections) {
            if (c.getState() == ConnectionState.DISCONNECTED && c.getEraseAfter() == null) {
                continue;
            }
            var cause = new Cause(
                    "WORKSPACE_PURGED",
                    "SYSTEM",
                    "workspace-purge",
                    "workspace-" + workspaceId + "-purge-" + c.getId(),
                    "Cascade from workspace PURGE");
            if (strategies.kinds().contains(c.getKind())) {
                var ref = new WorkspaceConnectionRef(c.getKind(), workspaceId, c.getProviderAccountId(), c.getId());
                connectionLifecycle.disconnectForErasure(c, cause, () -> erasures.erase(ref));
            } else {
                // The provider's purge contributor erases the data under this purge's fact.
                connectionLifecycle.disconnectForErasure(c, cause, () -> {});
            }
        }
        int unknown = connectionRepository.endOtherTools(
                workspaceId,
                tools.readableKinds().stream().map(IntegrationKind::name).toList());
        if (unknown > 0) {
            log.warn(
                    "Workspace purge ended connections of a tool that this server does not have."
                            + " What they installed at the provider stays there: workspaceId={}, connections={}",
                    workspaceId,
                    unknown);
        }
        // Last, because each disconnect above writes a row.
        audits.deleteAllByWorkspaceId(workspaceId);
    }

    /**
     * A disconnect that is still removing its footprint keeps a credential, which the erasure must not leave behind. A
     * runtime role without the removal must not purge, and any fault that is not the database's stays as it is.
     */
    private void removePending(Connection connection) {
        ConnectionProviderResourceCleanup removal = connectionProviderResourceCleanup.getObject();
        try {
            removal.removeForErasure(connection);
        } catch (DataAccessException | TransactionException e) {
            log.warn(
                    "Pending removal at a provider failed during workspace purge: kind={}, connectionId={}, error={}",
                    connection.getKind(),
                    connection.getId(),
                    e.getClass().getSimpleName());
            throw new WorkspacePurgeBlockedException(
                    "Hephaestus could not record the pending "
                            + connection.getKind().displayName()
                            + " removal, so it did not remove the workspace. Try again when the database is available.",
                    e);
        }
    }

    @Override
    public int getOrder() {
        return PURGE_ORDER;
    }
}
