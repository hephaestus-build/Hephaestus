package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

/** Only an existing, active workspace may make provider calls. */
class WorkspaceQueriesAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private ReviewScopeRepositoryRepository targets;

    @Mock
    private WorkspaceQueryService metadata;

    private final Workspace workspace = TestEntities.workspace(WS);
    private WorkspaceQueriesAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceQueriesAdapter(workspaces, targets, metadata);
    }

    @Test
    void shouldSkipTheWorkspaceQueryWhenNoIdsAreGiven() {
        assertThat(adapter.countActiveTeamWorkspaces(List.of())).isZero();

        verifyNoInteractions(workspaces);
    }

    @Test
    void anActiveWorkspaceIsActive() {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));

        assertThat(adapter.isActive(WS)).isTrue();
        assertThat(adapter.isActiveTeam(WS)).isTrue();
    }

    @Test
    void personalSpacesCannotRunProviderMaintenance() {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        ReflectionTestUtils.setField(workspace, "kind", WorkspaceKind.PERSONAL);
        assertThat(adapter.isActiveTeam(WS)).isFalse();
    }

    @Test
    void listsOnlyActiveTeamAccountsForProviderMaintenance() {
        when(workspaces.findByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace));
        workspace.setAccountLogin("group/subgroup");
        assertThat(adapter.activeSourceAccounts()).containsExactly(new SourceAccount(WS, "group/subgroup"));
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"ACTIVE"},
            mode = EnumSource.Mode.EXCLUDE)
    void aSuspendedOrPurgedWorkspaceIsNotActive(Workspace.WorkspaceStatus status) {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        ReflectionTestUtils.setField(workspace, "status", status);

        assertThat(adapter.isActive(WS)).isFalse();
        assertThat(adapter.isActiveTeam(WS)).isFalse();
    }

    @Test
    void aMissingWorkspaceIsNotActive() {
        when(workspaces.findById(WS)).thenReturn(Optional.empty());

        assertThat(adapter.isActive(WS)).isFalse();
        assertThat(adapter.isActiveTeam(WS)).isFalse();
    }
}
