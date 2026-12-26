package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
import java.util.List;
import java.util.Optional;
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
        return new WorkspaceScopeFilter(properties, new ConfiguredOrganizationFilter(properties), List.of());
    }

    private static WorkspaceScopeFilter excluding(String repository, @Nullable Long nativeId) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        var excluded = new ExcludedRepository(IntegrationKind.GITHUB, "https://github.com", repository, nativeId);
        return new WorkspaceScopeFilter(
                properties, new ConfiguredOrganizationFilter(properties), List.of(() -> Optional.of(excluded)));
    }

    @Test
    void shouldKeepAnExcludedRepositoryOutByItsIdUnderAnyName() {
        WorkspaceScopeFilter filter = excluding("acme/reports", 5L);

        assertThat(filter.isActive()).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("Acme/Reports", 5L)).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("acme/renamed", 5L)).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("acme/product", 6L)).isTrue();
        assertThat(filter.exclusionsOf(5L)).hasSize(1);
        assertThat(filter.exclusionsOf(6L)).isEmpty();
        // A GitLab project on the same path is another repository, so the allow-lists alone decide.
        assertThat(filter.isRepositoryAllowed("acme/reports")).isTrue();
    }

    @Test
    void shouldLeaveAnotherRepositoryUnderTheExcludedNameAloneButLetNoNewOneIn() {
        WorkspaceScopeFilter filter = excluding("acme/reports", 5L);

        assertThat(filter.isGitHubRepositoryAllowed("acme/reports", 6L)).isTrue();
        assertThat(filter.refusesNew("Acme/Reports", 6L)).isTrue();
        assertThat(filter.refusesNew("acme/renamed", 5L)).isTrue();
        assertThat(filter.refusesNew("acme/product", 6L)).isFalse();
    }

    @Test
    void shouldGoByTheNameWhileOneIdIsNotKnownButTakeNothingAway() {
        WorkspaceScopeFilter withoutId = excluding("acme/reports", null);

        assertThat(withoutId.isGitHubRepositoryAllowed("Acme/Reports", 5L)).isFalse();
        assertThat(withoutId.isGitHubRepositoryAllowed("acme/product", 5L)).isTrue();
        assertThat(withoutId.exclusionsOf(5L)).isEmpty();
        assertThat(excluding("acme/reports", 5L).isGitHubRepositoryAllowed("Acme/Reports", null))
                .isFalse();
    }

    @Test
    void shouldKeepAnExcludedRepositoryOutUnlessTheSourceIsAnotherTool() {
        WorkspaceScopeFilter filter = excluding("acme/reports", 5L);
        Workspace workspace = workspace("acme");

        assertThat(filter.mayMonitor(workspace, IntegrationKind.GITHUB, monitor("acme/renamed", 5L)))
                .isFalse();
        assertThat(filter.mayMonitor(workspace, null, monitor("Acme/Reports", 5L)))
                .isFalse();
        assertThat(filter.mayMonitor(workspace, IntegrationKind.GITLAB, monitor("Acme/Reports", 5L)))
                .isTrue();
        assertThat(filter.mayMonitor(workspace, IntegrationKind.GITHUB, monitor("acme/product", 6L)))
                .isTrue();
    }

    @Test
    void shouldJudgeARepositoryByItsWorkspaceAccountOnlyWhenItLiesInside() {
        WorkspaceScopeFilter filter = filter(Set.of("Acme/Platform", "partner"), Set.of());
        Workspace platform = workspace("acme/platform");

        assertThat(filter.mayMonitor(platform, IntegrationKind.GITLAB, monitor("Acme/platform/team/api", 6L)))
                .isTrue();
        assertThat(filter.mayMonitor(platform, IntegrationKind.GITHUB, monitor("partner/moved", 6L)))
                .isTrue();
        assertThat(filter.mayMonitor(platform, IntegrationKind.GITHUB, monitor("acme/platform-two", 6L)))
                .isFalse();
        assertThat(filter.mayMonitor(workspace("acme"), IntegrationKind.GITLAB, monitor("acme/platform/api", 6L)))
                .isFalse();
    }

    @Test
    void shouldSynchronizeAMonitoredRepositoryOnlyWhenTheListsAllowItsWorkspaceAndItself() {
        assertThat(filter(Set.of(), Set.of()).isSynchronized("acme", "acme/api"))
                .isTrue();

        WorkspaceScopeFilter organizations = filter(Set.of("Acme/Platform", "partner"), Set.of());
        assertThat(organizations.isSynchronized("acme/platform", "acme/platform/team/api"))
                .isTrue();
        assertThat(organizations.isSynchronized("acme/platform", "partner/moved"))
                .isTrue();
        assertThat(organizations.isSynchronized("acme/platform", "acme/platform-two"))
                .isFalse();
        // No recurring sync runs in this workspace, although the list names the owner of the repository.
        assertThat(organizations.isSynchronized("acme", "partner/moved")).isFalse();

        WorkspaceScopeFilter repositories = filter(Set.of(), Set.of("Acme/Api"));
        assertThat(repositories.isSynchronized("acme", "acme/api")).isTrue();
        assertThat(repositories.isSynchronized("acme", "acme/web")).isFalse();
    }

    private static RepositoryToMonitor monitor(String nameWithOwner, long nativeId) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(nameWithOwner);
        monitor.setNativeId(nativeId);
        return monitor;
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
