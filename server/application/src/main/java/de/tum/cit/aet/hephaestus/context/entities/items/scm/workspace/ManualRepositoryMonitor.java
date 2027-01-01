package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import org.jspecify.annotations.Nullable;

/** Confirms the repository on its host before granting a monitor under the connection lock. */
public interface ManualRepositoryMonitor {
    IntegrationKind kind();

    RepositoryMonitor add(
            SyncedWorkspace workspace, ActiveConnection source, String nameWithOwner, @Nullable Long expectedNativeId);
}
