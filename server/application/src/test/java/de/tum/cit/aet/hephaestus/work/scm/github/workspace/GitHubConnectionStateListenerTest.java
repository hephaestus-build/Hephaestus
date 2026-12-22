package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.connection.GitHubSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.core.task.AsyncTaskExecutor;

class GitHubConnectionStateListenerTest extends BaseUnitTest {

    @Mock
    private ConnectionSources sources;

    @Mock
    private GitHubWorkspaceDataSyncTrigger dataSyncTrigger;

    @Mock
    private AsyncTaskExecutor monitoringExecutor;

    private GitHubConnectionStateListener listener;

    @BeforeEach
    void setUp() {
        listener = new GitHubConnectionStateListener(sources, dataSyncTrigger, monitoringExecutor);
    }

    private void runExecutorSynchronously() {
        doAnswer(invocation -> {
                    invocation.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(monitoringExecutor)
                .execute(any(Runnable.class));
    }

    @Test
    void patActivation_recordsInitialSyncOnce() {
        runExecutorSynchronously();
        when(sources.findActiveGitHub(5L))
                .thenReturn(Optional.of(
                        new GitHubSource(42L, AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://github.com", "pat")));

        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITHUB));

        verify(dataSyncTrigger).syncAllRepositories(5L);
    }

    @Test
    void appActivation_isNotSyncedHere() {
        when(sources.findActiveGitHub(5L))
                .thenReturn(Optional.of(
                        new GitHubSource(42L, AuthMode.INSTALLATION_APP, 100L, "https://github.com", "100")));

        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITHUB));

        verify(dataSyncTrigger, never()).syncAllRepositories(anyLong());
        verifyNoInteractions(monitoringExecutor);
    }

    @Test
    void nonGithubActivation_isIgnored() {
        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITLAB));

        verifyNoInteractions(sources, dataSyncTrigger, monitoringExecutor);
    }
}
