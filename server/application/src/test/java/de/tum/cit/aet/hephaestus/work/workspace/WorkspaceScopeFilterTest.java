package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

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

        assertThat(filter.mayMonitor("acme", gitHubToken(1, "https://github.com"), monitor("acme/renamed", 5L)))
                .isFalse();
        assertThat(filter.mayMonitor("acme", gitLab(2, 42, "https://gitlab.example.test"), monitor("Acme/Reports", 5L)))
                .isTrue();
        assertThat(filter.mayMonitor("acme", gitHubToken(1, "https://github.com"), monitor("acme/product", 6L)))
                .isTrue();
    }

    @Test
    void shouldApplyAnExclusionOnlyOnItsServerWhenNamesAndIdsCollide() {
        var properties = new SyncSchedulerProperties(
                7, "0 0 3 * * *", 15, null, new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        var excluded = new ExcludedRepository(IntegrationKind.GITLAB, "https://one.example.test", "acme/api", 7L);
        var filter = new WorkspaceScopeFilter(
                properties, new ConfiguredOrganizationFilter(properties), List.of(() -> Optional.of(excluded)));
        var one = gitLab(11, 42, "https://ONE.example.test:443/");
        var two = gitLab(12, 42, "https://two.example.test");
        var monitor = monitor("acme/api", 7L);

        assertThat(filter.mayMonitor("acme", one, monitor)).isFalse();
        assertThat(filter.mayMonitor("acme", two, monitor)).isTrue();
        assertThat(filter.refusesNew("acme/api", null, one)).isTrue();
        assertThat(filter.refusesNew("acme/api", 7L, two)).isFalse();
        assertThat(filter.refusesNew("acme/api", 7L)).isFalse();
        assertThat(filter.excludesGitHubId(7L)).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("acme/api", 7L)).isTrue();
    }

    @Test
    void shouldJudgeARepositoryByItsWorkspaceAccountOnlyWhenItLiesInside() {
        WorkspaceScopeFilter filter = filter(Set.of("Acme/Platform", "partner"), Set.of());

        assertThat(filter.mayMonitor(
                        "acme/platform",
                        gitLab(2, 42, "https://gitlab.example.test"),
                        monitor("Acme/platform/team/api", 6L)))
                .isTrue();
        assertThat(filter.mayMonitor(
                        "acme/platform", gitHubToken(1, "https://github.com"), monitor("partner/moved", 6L)))
                .isTrue();
        assertThat(filter.mayMonitor(
                        "acme/platform", gitHubToken(1, "https://github.com"), monitor("acme/platform-two", 6L)))
                .isFalse();
        assertThat(filter.mayMonitor(
                        "acme", gitLab(2, 42, "https://gitlab.example.test"), monitor("acme/platform/api", 6L)))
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

    @Test
    void shouldAllowRepositoriesOfAnAllowedNestedGroupWithoutAllowingItsSiblings() {
        WorkspaceScopeFilter filter = filter(Set.of("course.fixture.invalid/workshop"), Set.of());

        assertThat(filter.isGroupRepositoryAllowed(
                        "course.fixture.invalid/workshop", "course.fixture.invalid/workshop/team1/project"))
                .isTrue();
        String sibling = "course.fixture.invalid/other-course";
        assertThat(filter.isGroupRepositoryAllowed(sibling, sibling + "/project"))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(Discovery.class)
    void shouldStartMonitoringNoRepositoryWhenTheWorkspaceSelectedItsRepositories(Discovery discovery) {
        assertThat(filter(Set.of(), Set.of())
                        .startsMonitoring("course/workshop", true, "course/workshop/project", discovery))
                .isFalse();
    }

    @Test
    void shouldStartMonitoringTheWholeGroupAtSetupAndOnlyAllowedRepositoriesLater() {
        WorkspaceScopeFilter filter = filter(Set.of("course/workshop"), Set.of("course/workshop/allowed"));

        assertThat(filter.startsMonitoring("course/workshop", false, "course/workshop/other", Discovery.SETUP))
                .isTrue();
        assertThat(filter.startsMonitoring("course/workshop", false, "course/workshop/other", Discovery.LATER))
                .isFalse();
        assertThat(filter.startsMonitoring("course/workshop", false, "course/workshop/allowed", Discovery.LATER))
                .isTrue();
        assertThat(filter.startsMonitoring("course/sibling", false, "course/workshop/allowed", Discovery.LATER))
                .isFalse();
    }

    @Test
    void shouldStillRequireTheExactRepositoryWhenRepositoriesAreFiltered() {
        WorkspaceScopeFilter filter = filter(Set.of(), Set.of("course.fixture.invalid/workshop/allowed"));

        assertThat(filter.isGroupRepositoryAllowed(
                        "course.fixture.invalid/workshop", "course.fixture.invalid/workshop/allowed"))
                .isTrue();
        assertThat(filter.isGroupRepositoryAllowed(
                        "course.fixture.invalid/workshop", "course.fixture.invalid/workshop/other"))
                .isFalse();
    }
}
