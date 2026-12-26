package de.tum.cit.aet.hephaestus.workspaces;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.event.WorkspacesInitializedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.support.TaskExecutorAdapter;

class WorkspaceStartupListenerTest extends BaseUnitTest {

    @Mock
    private WorkspaceActivationService activation;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private WorkspaceProvisioningHook first;

    @Mock
    private WorkspaceProvisioningHook group;

    @Mock
    private WorkspaceProvisioningHook hook;

    @Test
    void shouldFinishTheStartWhenTheConnectedWorkspacesCannotBeRead() {
        when(activation.connectedWorkspaces()).thenThrow(new IllegalStateException("fixture"));
        when(workspaces.count()).thenReturn(3L);

        doThrow(new IllegalStateException("first")).when(first).reconcile();
        new WorkspaceStartupListener(
                        activation,
                        workspaces,
                        events,
                        new TaskExecutorAdapter(Runnable::run),
                        List.of(first, group, hook))
                .onApplicationReady();

        var order = inOrder(first, group, hook);
        order.verify(first).reconcile();
        order.verify(group).reconcile();
        order.verify(hook).reconcile();
        verify(events).publishEvent(new WorkspacesInitializedEvent(3));
        verify(activation).activateWorkspaces(Set.of());
    }
}
