package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;

/** Runs metadata fixtures through the workspace's existing record mapper. */
public final class WorkspaceSummaryFixtures {
    private WorkspaceSummaryFixtures() {}

    public static WorkspaceSummaryQuery summaries(WorkspaceRepository repository) {
        return new WorkspaceSummaryQueryAdapter(repository);
    }
}
