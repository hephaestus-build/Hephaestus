package de.tum.cit.aet.hephaestus.workspaces;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.core.task.support.TaskExecutorAdapter;

class WorkspaceStartupListenerTest extends BaseUnitTest {

    @Mock
    private WorkspaceProvisioningHook first;

    @Mock
    private WorkspaceProvisioningHook group;

    @Mock
    private WorkspaceProvisioningHook hook;

    @Test
    void shouldRunTheRemainingHooksAfterAFailure() {
        doThrow(new IllegalStateException("first")).when(first).reconcile();
        new WorkspaceStartupListener(new TaskExecutorAdapter(Runnable::run), List.of(first, group, hook))
                .onApplicationReady();

        var order = inOrder(first, group, hook);
        order.verify(first).reconcile();
        order.verify(group).reconcile();
        order.verify(hook).reconcile();
    }
}
