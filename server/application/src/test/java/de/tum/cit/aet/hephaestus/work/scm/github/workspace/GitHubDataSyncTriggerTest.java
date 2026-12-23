package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;

@Tag("unit")
class GitHubDataSyncTriggerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 41L;
    private static final long CONNECTION_ID = 99L;
    private static final long INSTALLATION_ID = 4242L;

    private final GitHubDataSyncService dataSyncService = mock(GitHubDataSyncService.class);
    private final SourceConnections sources = mock(SourceConnections.class, CALLS_REAL_METHODS);
    private final SyncJobService syncJobService = mock(SyncJobService.class);
    private final WorkspaceRepositoryMonitorService monitorService = mock(WorkspaceRepositoryMonitorService.class);
    private final SyncJobHandle handle = mock(SyncJobHandle.class);

    @Test
    void singleTargetSyncRunsInsideLifecycleJobForActiveConnection() {
        var dataSyncService = mock(GitHubDataSyncService.class);
        var targetProvider = mock(SyncTargetProvider.class);
        var syncJobService = mock(SyncJobService.class);
        var target = mock(SyncTarget.class);
        var executor = mock(AsyncTaskExecutor.class);

        when(target.scopeId()).thenReturn(41L);
        when(targetProvider.findSyncTargetById(7L)).thenReturn(Optional.of(target));
        activeConnection(app());

        doAnswer(invocation -> {
                    Consumer<SyncJobHandle> body = invocation.getArgument(1);
                    body.accept(handle);
                    return null;
                })
                .when(syncJobService)
                .run(any(SyncJobRequest.class), any());
        doAnswer(invocation -> {
                    invocation.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(executor)
                .execute(any(Runnable.class));

        var trigger = new GitHubDataSyncTrigger(
                requiredProvider(dataSyncService),
                optionalProvider(targetProvider),
                sources,
                optionalProvider(syncJobService),
                absentProvider(),
                executor);

        trigger.syncSingleSyncTarget(7L);

        ArgumentCaptor<SyncJobRequest> request = ArgumentCaptor.forClass(SyncJobRequest.class);
        verify(syncJobService).run(request.capture(), any());
        assertThat(request.getValue())
                .extracting(
                        SyncJobRequest::workspaceId,
                        SyncJobRequest::connectionId,
                        SyncJobRequest::type,
                        SyncJobRequest::trigger)
                .containsExactly(41L, 99L, SyncJobType.INITIAL, SyncJobTrigger.LIFECYCLE);
        verify(dataSyncService).syncAddedTarget(target);
    }

    @Test
    void shouldReconcileAppRepositoriesWithoutFullSyncWhenFullStartupSyncIsDisabled() {
        activeConnection(app());
        when(monitorService.ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true))
                .thenReturn(true);
        runJobBodies();

        startupTrigger(optionalProvider(syncJobService)).syncOnStartup(WORKSPACE_ID, false);

        assertThat(lifecycleJob().type()).isEqualTo(SyncJobType.RECONCILIATION);
        verify(monitorService).ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true);
        verifyNoInteractions(dataSyncService);
    }

    @Test
    void shouldReconcileAppRepositoriesBeforeFullSyncInOneLifecycleJobWhenFullStartupSyncIsEnabled() {
        activeConnection(app());
        when(monitorService.ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true))
                .thenReturn(true);
        runJobBodies();

        startupTrigger(optionalProvider(syncJobService)).syncOnStartup(WORKSPACE_ID, true);

        assertThat(lifecycleJob())
                .extracting(
                        SyncJobRequest::workspaceId,
                        SyncJobRequest::connectionId,
                        SyncJobRequest::type,
                        SyncJobRequest::trigger)
                .containsExactly(WORKSPACE_ID, CONNECTION_ID, SyncJobType.RECONCILIATION, SyncJobTrigger.LIFECYCLE);
        InOrder order = inOrder(monitorService, dataSyncService);
        order.verify(monitorService).ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true);
        order.verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
        verify(dataSyncService, never()).syncAllRepositories(anyLong());
    }

    @Test
    void shouldSyncAnAddedRepositoryAfterTheJobThatRunsOnTheConnection() {
        var targetProvider = mock(SyncTargetProvider.class);
        var target = mock(SyncTarget.class);
        when(target.id()).thenReturn(7L);
        when(target.scopeId()).thenReturn(WORKSPACE_ID);
        when(targetProvider.findSyncTargetById(7L)).thenReturn(Optional.of(target));
        when(dataSyncService.syncAddedTarget(target)).thenReturn(true);
        activeConnection(app());
        SyncJob activeJob = mock(SyncJob.class);
        doThrow(new SyncJobConflictException(activeJob))
                .doAnswer(invocation -> {
                    invocation.<Consumer<SyncJobHandle>>getArgument(1).accept(handle);
                    return null;
                })
                .when(syncJobService)
                .run(any(SyncJobRequest.class), any());

        waitingTrigger(targetProvider).syncSingleSyncTarget(7L);

        verify(dataSyncService).syncAddedTarget(target);
    }

    @Test
    @Timeout(10)
    void shouldStopWaitingForAnAddedRepositoryThatWasRemoved() {
        var targetProvider = mock(SyncTargetProvider.class);
        var target = mock(SyncTarget.class);
        when(target.id()).thenReturn(7L);
        when(target.scopeId()).thenReturn(WORKSPACE_ID);
        when(targetProvider.findSyncTargetById(7L))
                .thenReturn(Optional.of(target))
                .thenReturn(Optional.empty());
        activeConnection(app());
        SyncJob activeJob = mock(SyncJob.class);
        doThrow(new SyncJobConflictException(activeJob)).when(syncJobService).run(any(SyncJobRequest.class), any());

        waitingTrigger(targetProvider).syncSingleSyncTarget(7L);

        verify(syncJobService).run(any(SyncJobRequest.class), any());
        verifyNoInteractions(dataSyncService);
    }

    /** Runs each task at once, and tries again without a pause. */
    private GitHubDataSyncTrigger waitingTrigger(SyncTargetProvider targetProvider) {
        return new GitHubDataSyncTrigger(
                lazyProvider(dataSyncService),
                optionalProvider(targetProvider),
                sources,
                optionalProvider(syncJobService),
                absentProvider(),
                new TaskExecutorAdapter(Runnable::run),
                Duration.ZERO);
    }

    @Test
    void shouldSkipAppStartupWorkWhenAnotherJobIsActive() {
        activeConnection(app());
        SyncJob activeJob = mock(SyncJob.class);
        when(activeJob.getId()).thenReturn(7L);
        when(activeJob.getConnectionId()).thenReturn(CONNECTION_ID);
        doThrow(new SyncJobConflictException(activeJob)).when(syncJobService).run(any(SyncJobRequest.class), any());

        startupTrigger(optionalProvider(syncJobService)).syncOnStartup(WORKSPACE_ID, true);

        verifyNoInteractions(monitorService, dataSyncService);
    }

    @Test
    void shouldSkipAppStartupWorkWhenSyncJobServiceIsUnavailable() {
        activeConnection(app());

        startupTrigger(absentProvider()).syncOnStartup(WORKSPACE_ID, true);

        verifyNoInteractions(monitorService, dataSyncService);
    }

    @Test
    void shouldRunPatStartupSyncAsInitialLifecycleJobOnlyWhenFullStartupSyncIsEnabled() {
        activeConnection(gitHubToken(CONNECTION_ID, "https://github.com"));
        runJobBodies();
        GitHubDataSyncTrigger trigger = startupTrigger(optionalProvider(syncJobService));

        trigger.syncOnStartup(WORKSPACE_ID, false);
        verifyNoInteractions(syncJobService, dataSyncService);

        trigger.syncOnStartup(WORKSPACE_ID, true);
        assertThat(lifecycleJob().type()).isEqualTo(SyncJobType.INITIAL);
        verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
        verifyNoInteractions(monitorService);
    }

    /** No webhook names every repository of an installation on all repositories. */
    @Test
    void shouldReadTheRepositoriesOfANewInstallationBeforeItsFirstSyncInOneInitialJob() {
        activeConnection(app());
        when(monitorService.ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true))
                .thenReturn(true);
        runJobBodies();

        startupTrigger(optionalProvider(syncJobService)).syncNewConnection(WORKSPACE_ID);

        assertThat(lifecycleJob())
                .extracting(SyncJobRequest::connectionId, SyncJobRequest::type, SyncJobRequest::trigger)
                .containsExactly(CONNECTION_ID, SyncJobType.INITIAL, SyncJobTrigger.LIFECYCLE);
        InOrder order = inOrder(monitorService, dataSyncService);
        order.verify(monitorService).ensureAllInstallationRepositoriesCovered(INSTALLATION_ID, null, true);
        order.verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
    }

    @Test
    void shouldSyncOnlyTheMonitoredRepositoriesOfANewToken() {
        activeConnection(gitHubToken(CONNECTION_ID, "https://github.com"));
        runJobBodies();

        startupTrigger(optionalProvider(syncJobService)).syncNewConnection(WORKSPACE_ID);

        assertThat(lifecycleJob().type()).isEqualTo(SyncJobType.INITIAL);
        verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
        verifyNoInteractions(monitorService);
    }

    @Test
    void shouldTrackAnAppConnectionThatDoesNotKnowItsInstallation() {
        activeConnection(gitHubApp(CONNECTION_ID, null));
        runJobBodies();

        startupTrigger(optionalProvider(syncJobService)).syncOnStartup(WORKSPACE_ID, true);

        assertThat(lifecycleJob().connectionId()).isEqualTo(CONNECTION_ID);
        verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
        verify(dataSyncService, never()).syncAllRepositories(WORKSPACE_ID);
    }

    private static SourceConnection app() {
        return gitHubApp(CONNECTION_ID, INSTALLATION_ID);
    }

    private void activeConnection(SourceConnection source) {
        when(sources.findActive(WORKSPACE_ID)).thenReturn(Optional.of(source));
    }

    private void runJobBodies() {
        doAnswer(invocation -> {
                    Consumer<SyncJobHandle> body = invocation.getArgument(1);
                    body.accept(handle);
                    return null;
                })
                .when(syncJobService)
                .run(any(SyncJobRequest.class), any());
    }

    private SyncJobRequest lifecycleJob() {
        ArgumentCaptor<SyncJobRequest> request = ArgumentCaptor.forClass(SyncJobRequest.class);
        verify(syncJobService).run(request.capture(), any());
        return request.getValue();
    }

    private GitHubDataSyncTrigger startupTrigger(ObjectProvider<SyncJobService> jobServiceProvider) {
        return new GitHubDataSyncTrigger(
                lazyProvider(dataSyncService),
                absentProvider(),
                sources,
                jobServiceProvider,
                lazyProvider(monitorService),
                mock(AsyncTaskExecutor.class));
    }

    private static <T> ObjectProvider<T> requiredProvider(T value) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(value);
        return provider;
    }

    private static <T> ObjectProvider<T> lazyProvider(T value) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getObject()).thenReturn(value);
        lenient().when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private static <T> ObjectProvider<T> optionalProvider(T value) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private static <T> ObjectProvider<T> absentProvider() {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        return provider;
    }
}
