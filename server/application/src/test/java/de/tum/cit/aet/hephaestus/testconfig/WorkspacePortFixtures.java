package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.WorkspaceMembershipsAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.adapter.WorkspaceQueriesAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import java.util.Optional;

/** Existing workspace fixtures pass through the real record and command boundary. */
public final class WorkspacePortFixtures {
    private WorkspacePortFixtures() {}

    public static WorkspaceQueries queries(WorkspaceRepository repository) {
        return new WorkspaceQueriesAdapter(repository, mock(), mock(WorkspaceQueryService.class), mock());
    }

    public static WorkspaceMemberships memberships(MembershipRepository memberships) {
        return new WorkspaceMembershipsAdapter(
                memberships, mock(WorkspaceRepository.class), mock(MembershipService.class), mock(AuditLog.class));
    }

    public static WorkspaceQueries.ReviewWorkspace reviewWorkspace(Workspace workspace) {
        var repository = mock(WorkspaceRepository.class);
        when(repository.findById(workspace.getId())).thenReturn(Optional.of(workspace));
        return queries(repository).findById(workspace.getId()).orElseThrow();
    }
}
