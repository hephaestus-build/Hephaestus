package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;

class GitHubWorkspaceProvisioningAdapterDeletionTest extends BaseUnitTest {

    private static final long INSTALLATION_ID = 5001L;

    @Mock
    private GitHubInstallationLifecycle installationLifecycle;

    @Mock
    private WorkspaceRepositoryMonitorService repositoryMonitorService;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private GitHubWorkspaceDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    @Mock
    private GitHubInstallationProvisioning installationProvisioning;

    private GitHubWorkspaceProvisioningAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new GitHubWorkspaceProvisioningAdapter(
                installationLifecycle,
                installationProvisioning,
                repositoryMonitorService,
                workspaceScopeFilter,
                dataSyncTrigger,
                monitoringExecutor);
    }

    @Test
    @DisplayName("installation.deleted closes the workspace")
    void onInstallationDeleted_closesTheWorkspace() {
        adapter.onInstallationDeleted(INSTALLATION_ID);

        verify(installationLifecycle).closeWorkspaceForInstallation(INSTALLATION_ID);
        verify(installationLifecycle, never()).suspendForInstallation(anyLong());
        verify(installationLifecycle, never()).resumeForInstallation(anyLong());
    }

    @Test
    @DisplayName("installation.deleted keeps the monitored repositories of the closed workspace")
    void onInstallationDeleted_keepsTheMonitors() {
        adapter.onInstallationDeleted(INSTALLATION_ID);

        verify(repositoryMonitorService, never()).removeAllRepositoriesFromMonitor(anyLong(), anyBoolean());
    }

    @Test
    @DisplayName("suspension still uses the plain status transition")
    void onInstallationSuspended_stillWritesStatusOnly() {
        adapter.onInstallationSuspended(INSTALLATION_ID);

        verify(installationLifecycle).suspendForInstallation(INSTALLATION_ID);
        verify(installationLifecycle, never()).closeWorkspaceForInstallation(anyLong());
    }

    @Test
    void shouldReleaseTheProviderPauseWithoutASync() {
        adapter.onInstallationResumed(INSTALLATION_ID);

        verify(installationLifecycle).resumeForInstallation(INSTALLATION_ID);
        verifyNoInteractions(dataSyncTrigger, monitoringExecutor);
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
