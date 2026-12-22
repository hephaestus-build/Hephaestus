package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class WorkspaceRootsAdapterTest extends BaseUnitTest {

    @Test
    void shouldFindNoWorkspaceForAConnectionAfterThePurge() {
        WorkspaceRepository workspaces = mock();
        when(workspaces.findUnpurgedByIdForUpdate(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> new WorkspaceRootsAdapter(workspaces, mock(), mock()).beginConnection(42L))
                .isInstanceOf(EntityNotFoundException.class);
    }
}
