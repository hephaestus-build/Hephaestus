package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.WorkspaceDataSyncTrigger;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncCredential;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;

class WorkspaceActivationServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private WorkspaceScopeFilter workspaceScopeFilter;

    @Mock
    private WorkspaceSourceConnection sourceConnection;

    @Mock
    private WorkspaceDataSyncTrigger gitHubTrigger;

    @Mock
    private WorkspaceDataSyncTrigger gitLabTrigger;

    private WorkspaceActivationService service;

    @BeforeEach
    void setUp() {
        when(gitHubTrigger.kind()).thenReturn(IntegrationKind.GITHUB);
        when(gitLabTrigger.kind()).thenReturn(IntegrationKind.GITLAB);
        when(workspaceScopeFilter.isWorkspaceAllowed(any(Workspace.class))).thenReturn(true);
        // Runs each activation on the calling thread, so the assertions see its effects.
        service = activationService(true, new TaskExecutorAdapter(Runnable::run));
    }

    private WorkspaceActivationService activationService(boolean fullStartupSync, AsyncTaskExecutor executor) {
        SyncSchedulerProperties syncProps = new SyncSchedulerProperties(
                fullStartupSync,
                7,
                "0 0 3 * * *",
                15,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        return new WorkspaceActivationService(
                syncProps,
                workspaceRepository,
                workspaceScopeFilter,
                sourceConnection,
                List.of(gitHubTrigger, gitLabTrigger),
                executor);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin("org-" + id);
        return workspace;
    }

    private void gitLab(long workspaceId) {
        when(sourceConnection.syncCredential(workspaceId)).thenReturn(new SyncCredential.Present());
        when(sourceConnection.activeKind(workspaceId)).thenReturn(Optional.of(IntegrationKind.GITLAB));
    }

    /** A GitHub App connection has no stored token to read. */
    private void gitHubApp(long workspaceId) {
        when(sourceConnection.syncCredential(workspaceId)).thenReturn(new SyncCredential.NotNeeded());
        when(sourceConnection.activeKind(workspaceId)).thenReturn(Optional.of(IntegrationKind.GITHUB));
    }

    @Test
    void shouldActivateHealthyWorkspacesWhenAnotherWorkspaceCredentialIsUnreadable() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace(5), workspace(9), workspace(12)));
        when(sourceConnection.syncCredential(5)).thenReturn(new SyncCredential.Unreadable(50, IntegrationKind.GITLAB));
        gitLab(9);
        gitHubApp(12);

        service.activateAllWorkspaces();

        verify(gitLabTrigger).syncOnStartup(9, true);
        verify(gitHubTrigger).syncOnStartup(12, true);
        verify(gitLabTrigger, never()).syncOnStartup(eq(5L), anyBoolean());
    }

    @Test
    void shouldSkipPatWorkspaceWithoutTokenWhenGitHubAppWorkspaceActivates() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(7), workspace(12)));
        when(sourceConnection.syncCredential(7)).thenReturn(new SyncCredential.Missing(IntegrationKind.GITHUB));
        gitHubApp(12);

        service.activateAllWorkspaces();

        verify(gitHubTrigger).syncOnStartup(12, true);
        verify(gitHubTrigger, never()).syncOnStartup(eq(7L), anyBoolean());
    }

    @Test
    void shouldRunStartupSyncWithoutFullSyncWhenFullStartupSyncIsDisabled() {
        service = activationService(false, new TaskExecutorAdapter(Runnable::run));
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(12)));
        gitHubApp(12);

        service.activateAllWorkspaces();

        verify(gitHubTrigger).syncOnStartup(12, false);
        verify(gitHubTrigger, never()).syncAllRepositories(anyLong());
    }

    @Test
    void shouldStartGitLabWorkspaceWhenGitHubStartupSyncIsStillRunning() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gitHubStarted = new CountDownLatch(1);
        CountDownLatch releaseGitHub = new CountDownLatch(1);
        try {
            service = activationService(true, new TaskExecutorAdapter(pool));
            when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                    .thenReturn(List.of(workspace(12), workspace(9)));
            gitHubApp(12);
            gitLab(9);
            doAnswer(inv -> {
                        gitHubStarted.countDown();
                        assertThat(releaseGitHub.await(10, TimeUnit.SECONDS)).isTrue();
                        return null;
                    })
                    .when(gitHubTrigger)
                    .syncOnStartup(12, true);

            service.activateAllWorkspaces();

            assertThat(gitHubStarted.await(5, TimeUnit.SECONDS)).isTrue();
            verify(gitLabTrigger, timeout(5_000)).syncOnStartup(9, true);
            assertThat(releaseGitHub.getCount()).isOne();
        } finally {
            releaseGitHub.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
