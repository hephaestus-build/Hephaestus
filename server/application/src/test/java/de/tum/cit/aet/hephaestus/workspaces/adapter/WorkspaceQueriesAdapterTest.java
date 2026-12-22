package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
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

/** Only an existing, active workspace may make provider calls. */
class WorkspaceQueriesAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private RepositoryToMonitorRepository monitors;

    @Mock
    private ReviewScopeRepositoryRepository targets;

    @Mock
    private WorkspaceQueryService metadata;

    @Mock
    private Workspace workspace;

    private WorkspaceQueriesAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceQueriesAdapter(workspaces, monitors, targets, metadata);
    }

    @Test
    void anActiveWorkspaceIsActive() {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        when(workspace.getStatus()).thenReturn(Workspace.WorkspaceStatus.ACTIVE);

        assertThat(adapter.isActive(WS)).isTrue();
        assertThat(adapter.isActiveTeam(WS)).isTrue();
    }

    @Test
    void personalSpacesCannotRunProviderMaintenance() {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        when(workspace.isPersonal()).thenReturn(true);
        assertThat(adapter.isActiveTeam(WS)).isFalse();
    }

    @Test
    void listsOnlyActiveTeamAccountsForProviderMaintenance() {
        when(workspaces.findByStatusAndKind(Workspace.WorkspaceStatus.ACTIVE, WorkspaceKind.TEAM))
                .thenReturn(List.of(workspace));
        when(workspace.getId()).thenReturn(WS);
        when(workspace.getAccountLogin()).thenReturn("group/subgroup");
        assertThat(adapter.activeSourceAccounts()).containsExactly(new SourceAccount(WS, "group/subgroup"));
    }

    @ParameterizedTest
    @EnumSource(
            value = Workspace.WorkspaceStatus.class,
            names = {"ACTIVE"},
            mode = EnumSource.Mode.EXCLUDE)
    void aSuspendedOrPurgedWorkspaceIsNotActive(Workspace.WorkspaceStatus status) {
        when(workspaces.findById(WS)).thenReturn(Optional.of(workspace));
        when(workspace.getStatus()).thenReturn(status);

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
