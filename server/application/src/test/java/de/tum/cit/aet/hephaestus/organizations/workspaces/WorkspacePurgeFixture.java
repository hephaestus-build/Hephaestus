package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;

/** Start at the database step for tests of an idle workspace with no owner request or provider calls. */
public final class WorkspacePurgeFixture {
    private WorkspacePurgeFixture() {}

    public static Workspace purgeIdle(WorkspaceLifecycleService lifecycle, String slug) {
        long id = lifecycle.requireWorkspace(slug).getId();
        return OrganizationJobs.workspace(id).call(() -> lifecycle.purgeAfterProviderCleanup(id, slug));
    }
}
