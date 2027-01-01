package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;

public final class WorkspaceSummaryFixtures {
    private WorkspaceSummaryFixtures() {}

    /** Runs metadata fixtures through the workspace's existing record mapper. */
    public static WorkspaceSummaryQuery summaries(WorkspaceRepository repository) {
        return new WorkspaceSummaryQueryAdapter(repository);
    }

    public static WorkspaceFacts team(long workspaceId) {
        return new WorkspaceFacts(workspaceId, "team-" + workspaceId, "Team", false, WorkspaceFacts.State.ACTIVE);
    }

    /** Knows one workspace, and that it is active. */
    public static Workspaces active(long workspaceId) {
        var workspaces = mock(Workspaces.class);
        lenient().when(workspaces.find(workspaceId)).thenReturn(Optional.of(team(workspaceId)));
        return workspaces;
    }

    /** From now on, a fixture of {@link #active} says that the workspace is suspended. */
    public static void suspend(Workspaces workspaces, long workspaceId) {
        when(workspaces.find(workspaceId))
                .thenReturn(Optional.of(new WorkspaceFacts(
                        workspaceId, "team-" + workspaceId, "Team", false, WorkspaceFacts.State.SUSPENDED)));
    }

    public static void resume(Workspaces workspaces, long workspaceId) {
        when(workspaces.find(workspaceId)).thenReturn(Optional.of(team(workspaceId)));
    }
}
