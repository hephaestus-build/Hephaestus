package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.adapter.SyncedWorkspacesAdapter;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.IncorrectResultSizeDataAccessException;

@Tag("unit")
class WorkspaceContextResolverAdapterTest {

    private final WorkspaceRepository workspaces = mock(WorkspaceRepository.class);
    private final RepositoryToMonitorRepository monitors = mock(RepositoryToMonitorRepository.class);
    private final WorkspaceContextResolverAdapter resolver =
            new WorkspaceContextResolverAdapter(new SyncedWorkspacesAdapter(workspaces), monitors);

    @Test
    void shouldUseTheDispatchWorkspaceForOrganizationAndRepositoryLookups() {
        new IntegrationDispatchScope(42L).call(() -> {
            assertThat(resolver.findScopeIdByOrgLogin("shared")).contains(42L);
            assertThat(resolver.findScopeIdByRepositoryName("shared/repository"))
                    .contains(42L);
            return null;
        });
    }

    @Test
    void shouldLeaveInstallationDeliveryUnscopedAndRestoreTheOuterDelivery() {
        var workspace = new Workspace();
        workspace.setId(99L);
        when(workspaces.findByAccountLoginIgnoreCase("shared")).thenReturn(Optional.of(workspace));
        when(monitors.findWorkspaceIdsByNameWithOwner("shared/repository")).thenReturn(List.of(99L));
        new IntegrationDispatchScope(42L).call(() -> {
            new IntegrationDispatchScope(null).call(() -> {
                assertThat(resolver.findScopeIdByOrgLogin("shared")).isEmpty();
                assertThat(resolver.findScopeIdByRepositoryName("shared/repository"))
                        .isEmpty();
                return null;
            });
            assertThat(resolver.findScopeIdByOrgLogin("shared")).contains(42L);
            return null;
        });
    }

    @Test
    void shouldFindTheOnlyWorkspaceThatFollowsARepositoryAndChooseNoneOfSeveral() {
        when(monitors.findWorkspaceIdsByNameWithOwner("acme/none")).thenReturn(List.of());
        when(monitors.findWorkspaceIdsByNameWithOwner("acme/one")).thenReturn(List.of(99L));
        when(monitors.findWorkspaceIdsByNameWithOwner("acme/shared")).thenReturn(List.of(42L, 99L));

        assertThat(resolver.findScopeIdByRepositoryName("acme/none")).isEmpty();
        assertThat(resolver.findScopeIdByRepositoryName("acme/one")).contains(99L);
        assertThatThrownBy(() -> resolver.findScopeIdByRepositoryName("acme/shared"))
                .isInstanceOf(IncorrectResultSizeDataAccessException.class);
    }

    @Test
    void shouldRestoreLookupAfterFailedDispatch() {
        var workspace = new Workspace();
        workspace.setId(99L);
        when(workspaces.findByAccountLoginIgnoreCase("shared")).thenReturn(Optional.of(workspace));

        assertThatThrownBy(() -> new IntegrationDispatchScope(42L).call(() -> {
                    assertThat(resolver.findScopeIdByOrgLogin("shared")).contains(42L);
                    throw new IllegalStateException("failed dispatch");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(resolver.findScopeIdByOrgLogin("shared")).contains(99L);
    }
}
