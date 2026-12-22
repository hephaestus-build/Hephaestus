package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;

@Tag("unit")
class WorkspaceScopeFilterTest {

    private static WorkspaceScopeFilter filter(Set<String> organizations, Set<String> repositories) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters())
                .thenReturn(new SyncSchedulerProperties.FilterProperties(organizations, repositories));
        return new WorkspaceScopeFilter(properties, List.of());
    }

    private static WorkspaceScopeFilter excluding(String repository) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        return new WorkspaceScopeFilter(properties, List.of(repository::equalsIgnoreCase));
    }

    @Test
    void shouldRefuseAnExcludedRepositoryInAnyCaseWhileEveryOtherRepositoryStaysAllowed() {
        WorkspaceScopeFilter filter = excluding("acme/reports");

        assertThat(filter.isActive()).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("Acme/Reports")).isFalse();
        assertThat(filter.isExcluded("acme/reports")).isTrue();
        assertThat(filter.isGitHubRepositoryAllowed("acme/product")).isTrue();
        // A GitLab project on the same path is another repository, so the allow-lists alone decide.
        assertThat(filter.isRepositoryAllowed("acme/reports")).isTrue();
    }

    private static Workspace workspace(String accountLogin) {
        Workspace workspace = new Workspace();
        workspace.setAccountLogin(accountLogin);
        return workspace;
    }

    @Test
    void shouldAllowRepositoriesOfAnAllowedNestedGroupWithoutAllowingItsSiblings() {
        WorkspaceScopeFilter filter = filter(Set.of("course.fixture.invalid/workshop"), Set.of());

        assertThat(filter.isRepositoryAllowed(
                        workspace("course.fixture.invalid/workshop"), "course.fixture.invalid/workshop/team1/project"))
                .isTrue();
        String sibling = "course.fixture.invalid/other-course";
        assertThat(filter.isRepositoryAllowed(workspace(sibling), sibling + "/project"))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(Discovery.class)
    void shouldStartMonitoringNoRepositoryWhenTheWorkspaceSelectedItsRepositories(Discovery discovery) {
        var selected = new ProviderAccount("course/workshop", RepositorySelection.SELECTED);

        assertThat(filter(Set.of(), Set.of()).startsMonitoring(selected, "course/workshop/project", discovery))
                .isFalse();
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = RepositorySelection.class, names = "ALL")
    void shouldStartMonitoringTheWholeGroupAtSetupAndOnlyAllowedRepositoriesLater(
            @Nullable RepositorySelection selection) {
        var following = new ProviderAccount("course/workshop", selection);
        WorkspaceScopeFilter filter = filter(Set.of("course/workshop"), Set.of("course/workshop/allowed"));

        assertThat(filter.startsMonitoring(following, "course/workshop/other", Discovery.SETUP))
                .isTrue();
        assertThat(filter.startsMonitoring(following, "course/workshop/other", Discovery.LATER))
                .isFalse();
        assertThat(filter.startsMonitoring(following, "course/workshop/allowed", Discovery.LATER))
                .isTrue();
        assertThat(filter.startsMonitoring(
                        new ProviderAccount("course/sibling", selection), "course/workshop/allowed", Discovery.LATER))
                .isFalse();
    }

    @Test
    void shouldStillRequireTheExactRepositoryWhenRepositoriesAreFiltered() {
        WorkspaceScopeFilter filter = filter(Set.of(), Set.of("course.fixture.invalid/workshop/allowed"));
        Workspace workspace = workspace("course.fixture.invalid/workshop");

        assertThat(filter.isRepositoryAllowed(workspace, "course.fixture.invalid/workshop/allowed"))
                .isTrue();
        assertThat(filter.isRepositoryAllowed(workspace, "course.fixture.invalid/workshop/other"))
                .isFalse();
    }
}
