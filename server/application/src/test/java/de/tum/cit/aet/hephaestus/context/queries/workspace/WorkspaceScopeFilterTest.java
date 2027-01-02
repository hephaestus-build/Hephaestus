package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class WorkspaceScopeFilterTest {

    private static WorkspaceScopeFilter filter(Set<String> repositories) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(repositories));
        return new WorkspaceScopeFilter(properties);
    }

    @ParameterizedTest
    @EnumSource(Discovery.class)
    void shouldStartMonitoringNoRepositoryWhenTheWorkspaceSelectedItsRepositories(Discovery discovery) {
        assertThat(filter(Set.of()).startsMonitoring(true, "course/workshop/project", discovery))
                .isFalse();
    }

    @Test
    void shouldStartMonitoringTheWholeGroupAtSetupAndOnlyAllowedRepositoriesLater() {
        WorkspaceScopeFilter filter = filter(Set.of("course/workshop/allowed"));

        assertThat(filter.startsMonitoring(false, "course/workshop/other", Discovery.SETUP))
                .isTrue();
        assertThat(filter.startsMonitoring(false, "course/workshop/other", Discovery.LATER))
                .isFalse();
        assertThat(filter.startsMonitoring(false, "course/workshop/allowed", Discovery.LATER))
                .isTrue();
    }

    @Test
    void shouldStillRequireTheExactRepositoryWhenRepositoriesAreFiltered() {
        WorkspaceScopeFilter filter = filter(Set.of("course.fixture.invalid/workshop/allowed"));

        assertThat(filter.isRepositoryAllowed("course.fixture.invalid/workshop/allowed"))
                .isTrue();
        assertThat(filter.isRepositoryAllowed("course.fixture.invalid/workshop/other"))
                .isFalse();
    }
}
