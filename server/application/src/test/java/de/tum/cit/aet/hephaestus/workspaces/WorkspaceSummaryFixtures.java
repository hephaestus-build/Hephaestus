package de.tum.cit.aet.hephaestus.workspaces;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;

public final class WorkspaceSummaryFixtures {
    private WorkspaceSummaryFixtures() {}

    /** Runs metadata fixtures through the workspace's existing record mapper. */
    public static WorkspaceSummaryQuery summaries(WorkspaceRepository repository) {
        return new WorkspaceSummaryQueryAdapter(repository);
    }

    /** Knows one workspace, and that it is active. */
    public static WorkspaceSummaryQuery active(long workspaceId) {
        var workspaces = mock(WorkspaceSummaryQuery.class);
        lenient()
                .when(workspaces.findState(workspaceId))
                .thenReturn(Optional.of(new WorkspaceState(workspaceId, "active", "ACTIVE", true)));
        return workspaces;
    }

    /** From now on, a fixture of {@link #active} says that the workspace is suspended. */
    public static void suspend(WorkspaceSummaryQuery workspaces, long workspaceId) {
        when(workspaces.findState(workspaceId))
                .thenReturn(Optional.of(new WorkspaceState(workspaceId, "active", "SUSPENDED", false)));
    }

    public static void resume(WorkspaceSummaryQuery workspaces, long workspaceId) {
        when(workspaces.findState(workspaceId))
                .thenReturn(Optional.of(new WorkspaceState(workspaceId, "active", "ACTIVE", true)));
    }
}
