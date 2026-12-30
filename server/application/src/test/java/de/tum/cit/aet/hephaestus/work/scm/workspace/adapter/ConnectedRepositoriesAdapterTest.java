package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

/** The instance's filter decides about an event. {@code RepositoryAvailabilityIntegrationTest} reads the stored rows. */
class ConnectedRepositoriesAdapterTest extends BaseUnitTest {
    @Mock
    private RepositoryMonitorSources sources;

    @Mock
    private RepositoryMonitorQuery monitors;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private WorkspaceSyncStates states;

    @Mock
    private RepositoryMonitorCommands commands;

    @BeforeEach
    void setUp() {
        lenient().when(monitors.workspacesMonitoringPath("Acme/App")).thenReturn(List.of(7L, 9L));
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "any",
            value = {
                "any,   any,       true",
                "acme,  any,       true",
                "any,   acme/app,  true",
                "acme,  acme/app,  true",
                "other, any,       false",
                "any,   acme/docs, false",
                "acme,  acme/docs, false",
                "other, acme/app,  false",
            })
    void shouldNameTheFollowingWorkspacesOnlyWhenTheFilterAllowsTheRepository(
            @Nullable String organization, @Nullable String repository, boolean allowed) {
        var repositories = repositories(only(organization), only(repository));

        assertThat(repositories.workspacesFollowing("Acme/App")).isEqualTo(allowed ? List.of(7L, 9L) : List.of());
    }

    @Test
    void shouldKeepTheOrderOfTheReachableRepositories() {
        when(monitors.available(7L, 70L))
                .thenReturn(List.of(new MonitoredRepository("acme/app", 9L), new MonitoredRepository("acme/docs", 1L)));

        assertThat(repositories(Set.of(), Set.of()).reachableIds(7L, 70L)).containsExactly(9L, 1L);
    }

    /** The list of a workspace with all repositories fills with the first sync. */
    @Test
    void shouldStoreTheChoiceBeforeTheFirstRepositories() {
        var stored = new ArrayList<List<Object>>();
        doAnswer(call -> stored.add(List.of(call.getArguments()))).when(states).select(anyLong(), anyLong(), any());
        when(workspaces.findStateForUpdate(anyLong()))
                .thenAnswer(call -> Optional.of(new WorkspaceState(call.getArgument(0), "team", "ACTIVE", true)));
        when(commands.add(anyLong(), anyLong(), anyString(), anyLong())).thenAnswer(call -> {
            stored.add(List.of(call.getArguments()));
            return new RepositoryToMonitor();
        });
        var repositories = repositories(Set.of(), Set.of());

        repositories.followFirst(7L, 70L, RepositorySelection.ALL, List.of());
        repositories.followFirst(
                9L,
                90L,
                RepositorySelection.SELECTED,
                List.of(new SelectedRepository(5L, "acme/app"), new SelectedRepository(6L, "acme/docs")));

        assertThat(stored)
                .containsExactly(
                        List.of(7L, 70L, RepositorySelection.ALL),
                        List.of(9L, 90L, RepositorySelection.SELECTED),
                        List.of(9L, 90L, "acme/app", 5L),
                        List.of(9L, 90L, "acme/docs", 6L));
    }

    private ConnectedRepositoriesAdapter repositories(Set<String> organizations, Set<String> names) {
        var filter = new FilterProperties(organizations, names);
        var properties = new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, filter);
        return new ConnectedRepositoriesAdapter(
                sources,
                monitors,
                new WorkspaceScopeFilter(properties, new ConfiguredOrganizationFilter(properties), List.of()),
                mock(),
                mock(),
                workspaces,
                states,
                commands);
    }

    private static Set<String> only(@Nullable String name) {
        return name == null ? Set.of() : Set.of(name);
    }
}
