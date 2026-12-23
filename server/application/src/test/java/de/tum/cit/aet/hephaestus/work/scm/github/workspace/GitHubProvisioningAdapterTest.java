package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubProvisioningAdapterTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private GitHubInstallationLifecycle installationLifecycle;

    @Mock
    private WorkspaceRepositoryMonitorService repositoryMonitorService;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private GitHubInstallationProvisioning installationProvisioning;

    private GitHubProvisioningAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new GitHubProvisioningAdapter(
                installationLifecycle, installationProvisioning, repositoryMonitorService, workspaceScopeFilter);
    }

    @Test
    void shouldAddNoRepositoryThatTheScopeRefusesByItsId() {
        var refused = new RepositorySnapshot(8L, "acme/renamed", "renamed", true, Instant.EPOCH);
        var added = new RepositorySnapshot(9L, "acme/course", "course", true, Instant.EPOCH);
        when(workspaceScopeFilter.isRepositoryAllowed("acme/renamed")).thenReturn(true);
        when(workspaceScopeFilter.isRepositoryAllowed("acme/course")).thenReturn(true);
        when(workspaceScopeFilter.refusesNew("acme/renamed", 8L)).thenReturn(true);

        adapter.addRepositories(INSTALLATION_ID, List.of(refused, added));

        verify(repositoryMonitorService)
                .ensureRepositoryAndMonitorFromSnapshot(
                        INSTALLATION_ID, new InstallationRepository(9L, "acme/course", "course", true), Instant.EPOCH);
        verifyNoMoreInteractions(repositoryMonitorService);
    }

    @Test
    void shouldStoreTheReportedOrganizationWhenNoWorkspaceUsesTheInstallation() {
        var installation =
                new InstallationData(INSTALLATION_ID, 99L, "acme", AccountType.ORGANIZATION, null, List.of());
        when(installationLifecycle.updateRepositorySelection(INSTALLATION_ID, RepositorySelection.ALL))
                .thenReturn(Optional.empty());

        adapter.update(installation, "all");

        verify(installationProvisioning).recordOrganization(installation);
    }
}
