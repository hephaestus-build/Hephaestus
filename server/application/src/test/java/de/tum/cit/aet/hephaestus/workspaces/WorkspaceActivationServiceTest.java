package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSyncStart;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private OrganizationFilter organizations;

    private final RecordedStarts sync = new RecordedStarts();

    private WorkspaceActivationService service;

    /** Records whether each started workspace got the full sync. The workspaces 9 and 12 have a source. */
    private static class RecordedStarts implements WorkspaceSyncStart {
        final Map<Long, Boolean> started = new ConcurrentHashMap<>();

        @Override
        public boolean hasSource(long workspaceId) {
            return workspaceId == 9 || workspaceId == 12;
        }

        @Override
        public void start(WorkspaceContext workspace, boolean fullSync) {
            started.put(workspace.id(), fullSync);
        }
    }

    @BeforeEach
    void setUp() {
        lenient().when(organizations.allows(any())).thenReturn(true);
        // Runs each activation on the calling thread, so the assertions see its effects.
        service = activationService(true, new TaskExecutorAdapter(Runnable::run), sync);
    }

    private WorkspaceActivationService activationService(
            boolean fullStartupSync, AsyncTaskExecutor executor, WorkspaceSyncStart start) {
        SyncSchedulerProperties syncProps = new SyncSchedulerProperties(
                fullStartupSync,
                7,
                "0 0 3 * * *",
                15,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        return new WorkspaceActivationService(syncProps, workspaceRepository, organizations, start, executor);
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin("org-" + id);
        return workspace;
    }

    /** A connection that the server start makes begins its own first sync. */
    @Test
    void shouldNotStartAWorkspaceThatWasNotConnectedBeforeTheProvisioning() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(9), workspace(12)));

        service.activateWorkspaces(Set.of(12L));

        assertThat(sync.started).isEqualTo(Map.of(12L, true));
    }

    @Test
    void shouldNotStartAWorkspaceWhoseOrganizationIsFilteredOut() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(9), workspace(12)));
        when(organizations.allows("org-9")).thenReturn(false);

        service.activateWorkspaces(Set.of(9L, 12L));

        assertThat(sync.started).isEqualTo(Map.of(12L, true));
    }

    @Test
    void shouldStartAResumedWorkspaceWithTheFullSyncWhenAServerStartRunsNone() {
        service = activationService(false, new TaskExecutorAdapter(Runnable::run), sync);
        when(workspaceRepository.findById(12L)).thenReturn(Optional.of(workspace(12)));

        service.onResumed(new WorkspaceResumedEvent(12));

        assertThat(sync.started).isEqualTo(Map.of(12L, true));
    }

    @Test
    void shouldNotStartAResumedWorkspaceThatPausedAgain() {
        Workspace paused = workspace(12);
        paused.suspend();
        when(workspaceRepository.findById(12L)).thenReturn(Optional.of(paused));

        service.onResumed(new WorkspaceResumedEvent(12));

        assertThat(sync.started).isEmpty();
    }

    @Test
    void shouldFindOnlyTheWorkspacesWithASource() {
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(7), workspace(12)));

        assertThat(service.connectedWorkspaces()).containsExactly(12L);
    }

    /** The end of its pause starts the sync of a workspace. */
    @Test
    void shouldLeaveOutAWorkspaceThatIsPausedBeforeTheProvisioning() {
        var paused = workspace(9);
        paused.suspend();
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(paused, workspace(12)));

        assertThat(service.connectedWorkspaces()).containsExactly(12L);
    }

    @Test
    void shouldRunStartupSyncWithoutFullSyncWhenFullStartupSyncIsDisabled() {
        service = activationService(false, new TaskExecutorAdapter(Runnable::run), sync);
        when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM)).thenReturn(List.of(workspace(12)));

        service.activateWorkspaces(Set.of(12L));

        assertThat(sync.started).isEqualTo(Map.of(12L, false));
    }

    @Test
    void shouldStartAWorkspaceWhileTheStartupSyncOfAnotherOneIsStillRunning() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch firstRuns = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        var blocking = new RecordedStarts() {
            @Override
            public void start(WorkspaceContext workspace, boolean fullSync) {
                if (workspace.id() == 12) {
                    firstRuns.countDown();
                    try {
                        assertThat(releaseFirst.await(10, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                super.start(workspace, fullSync);
            }
        };
        try {
            service = activationService(true, new TaskExecutorAdapter(pool), blocking);
            when(workspaceRepository.findAllByKind(WorkspaceKind.TEAM))
                    .thenReturn(List.of(workspace(12), workspace(9)));

            service.activateWorkspaces(Set.of(9L, 12L));

            assertThat(firstRuns.await(5, TimeUnit.SECONDS)).isTrue();
            await().atMost(5, TimeUnit.SECONDS)
                    .untilAsserted(() -> assertThat(blocking.started).isEqualTo(Map.of(9L, true)));
        } finally {
            releaseFirst.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
