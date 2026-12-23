package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;

class GitHubProvisioningAdapterTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private GitHubInstallationLifecycle installationLifecycle;

    @Mock
    private WorkspaceRepositoryMonitorService repositoryMonitorService;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private GitHubDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    @Mock
    private GitHubInstallationProvisioning installationProvisioning;

    private GitHubProvisioningAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new GitHubProvisioningAdapter(
                installationLifecycle,
                installationProvisioning,
                repositoryMonitorService,
                workspaceScopeFilter,
                dataSyncTrigger,
                monitoringExecutor);
    }

    @Test
    void shouldAddNoRepositoryThatTheScopeRefusesByItsId() {
        var refused = new RepositorySnapshot(8L, "acme/renamed", "renamed", true, Instant.EPOCH);
        var added = new RepositorySnapshot(9L, "acme/course", "course", true, Instant.EPOCH);
        when(workspaceScopeFilter.isRepositoryAllowed("acme/renamed")).thenReturn(true);
        when(workspaceScopeFilter.isRepositoryAllowed("acme/course")).thenReturn(true);
        when(workspaceScopeFilter.refusesNew("acme/renamed", 8L)).thenReturn(true);

        adapter.onRepositoriesAdded(INSTALLATION_ID, List.of(refused, added));

        verify(repositoryMonitorService).ensureRepositoryAndMonitorFromSnapshot(INSTALLATION_ID, added);
        verify(repositoryMonitorService, never()).ensureRepositoryAndMonitorFromSnapshot(INSTALLATION_ID, refused);
    }

    @Test
    void shouldRunTheRequestedSyncOnceWithoutResumingTheWorkspace() {
        adapter.onInstallationSyncRequested(11L);

        var sync = ArgumentCaptor.forClass(Runnable.class);
        verify(monitoringExecutor).execute(sync.capture());
        verifyNoInteractions(installationLifecycle, dataSyncTrigger);
        sync.getValue().run();
        verify(dataSyncTrigger).syncAllRepositories(11L);
    }

    @Test
    void shouldStoreTheReportedOrganizationWhenNoWorkspaceUsesTheInstallation() {
        var installation =
                new InstallationData(INSTALLATION_ID, 99L, "acme", AccountType.ORGANIZATION, null, List.of());
        when(installationLifecycle.updateRepositorySelection(INSTALLATION_ID, RepositorySelection.ALL))
                .thenReturn(Optional.empty());

        adapter.onInstallationReported(installation, "all");

        verify(installationProvisioning).recordOrganization(installation);
    }
}
