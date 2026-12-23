package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;

/** The instance's filter decides about an event. {@code RepositoryAvailabilityIntegrationTest} reads the stored rows. */
class ConnectedRepositoriesAdapterTest extends BaseUnitTest {
    @Mock
    private RepositoryMonitorSources sources;

    @Mock
    private RepositoryMonitorQuery monitors;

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
        var filter = new FilterProperties(only(organization), only(repository));
        var properties = new SyncSchedulerProperties(false, 7, "0 0 3 * * *", 15, null, filter);
        var repositories =
                new ConnectedRepositoriesAdapter(sources, monitors, new WorkspaceScopeFilter(properties, List.of()));

        assertThat(repositories.workspacesFollowing("Acme/App")).isEqualTo(allowed ? List.of(7L, 9L) : List.of());
    }

    private static Set<String> only(@Nullable String name) {
        return name == null ? Set.of() : Set.of(name);
    }
}
