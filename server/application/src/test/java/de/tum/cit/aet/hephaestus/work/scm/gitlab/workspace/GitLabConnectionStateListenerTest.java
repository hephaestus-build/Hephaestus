package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitLabConnectionStateListenerTest extends BaseUnitTest {
    @Mock
    private GitLabWorkspaceInitializationService initService;

    private GitLabConnectionStateListener listener;

    @BeforeEach
    void setUp() {
        listener = new GitLabConnectionStateListener(initService);
    }

    @Test
    void shouldDispatchGitLabInitialization() {
        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITLAB));
        verify(initService).initializeAsync(5L);
    }

    @Test
    void shouldIgnoreOtherAdapters() {
        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITHUB));
        verifyNoInteractions(initService);
    }

    @Test
    void shouldLeaveInitializationDispatchFailuresToTheScheduledRepair() {
        doThrow(new IllegalStateException("provider unavailable"))
                .when(initService)
                .initializeAsync(5L);
        assertThatCode(() ->
                        listener.onActivated(new ConnectionLifecycleEvent.Activated(42L, 5L, IntegrationKind.GITLAB)))
                .doesNotThrowAnyException();
        verify(initService).initializeAsync(5L);
    }
}
