package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceActivationServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private OrganizationFilter organizations;

    private final List<Long> started = new ArrayList<>();

    private WorkspaceActivationService service;

    @BeforeEach
    void setUp() {
        lenient().when(organizations.allows(any())).thenReturn(true);
        service = new WorkspaceActivationService(
                workspaceRepository, organizations, workspace -> started.add(workspace.id()));
    }

    private static Workspace workspace(long id) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setAccountLogin("org-" + id);
        return workspace;
    }

    @Test
    void shouldNotStartAResumedWorkspaceWhoseOrganizationIsFilteredOut() {
        when(workspaceRepository.findById(9L)).thenReturn(Optional.of(workspace(9)));
        when(organizations.allows("org-9")).thenReturn(false);

        service.onResumed(new WorkspaceResumedEvent(9));

        assertThat(started).isEmpty();
    }

    @Test
    void shouldStartAResumedWorkspace() {
        when(workspaceRepository.findById(12L)).thenReturn(Optional.of(workspace(12)));

        service.onResumed(new WorkspaceResumedEvent(12));

        assertThat(started).containsExactly(12L);
    }

    @Test
    void shouldNotStartAResumedWorkspaceThatPausedAgain() {
        Workspace paused = workspace(12);
        paused.suspend();
        when(workspaceRepository.findById(12L)).thenReturn(Optional.of(paused));

        service.onResumed(new WorkspaceResumedEvent(12));

        assertThat(started).isEmpty();
    }
}
