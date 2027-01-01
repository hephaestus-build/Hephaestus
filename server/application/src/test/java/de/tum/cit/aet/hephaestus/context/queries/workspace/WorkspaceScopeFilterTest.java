package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion.ExcludedRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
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

    private static WorkspaceScopeFilter filter(Set<String> repositories) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(repositories));
        return new WorkspaceScopeFilter(properties, List.of());
    }

    private static WorkspaceScopeFilter excluding(String repository, @Nullable Long nativeId) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(Set.of()));
        var excluded = new ExcludedRepository(IntegrationKind.GITHUB, "https://github.com", repository, nativeId);
        return new WorkspaceScopeFilter(properties, List.of(() -> Optional.of(excluded)));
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

        assertThat(filter.mayMonitor(gitHubToken(1, "https://github.com"), "acme/renamed", 5L))
                .isFalse();
        assertThat(filter.mayMonitor(gitLab(2, 42, "https://gitlab.example.test"), "Acme/Reports", 5L))
                .isTrue();
        assertThat(filter.mayMonitor(gitHubToken(1, "https://github.com"), "acme/product", 6L))
                .isTrue();
    }

    @Test
    void shouldApplyAnExclusionOnlyOnItsServerWhenNamesAndIdsCollide() {
        var properties = new SyncSchedulerProperties(
                7, "0 0 3 * * *", 15, null, new SyncSchedulerProperties.FilterProperties(Set.of()));
        var excluded = new ExcludedRepository(IntegrationKind.GITLAB, "https://one.example.test", "acme/api", 7L);
        var filter = new WorkspaceScopeFilter(properties, List.of(() -> Optional.of(excluded)));
        var one = gitLab(11, 42, "https://ONE.example.test:443/");
        var two = gitLab(12, 42, "https://two.example.test");

        assertThat(filter.mayMonitor(one, "acme/api", 7L)).isFalse();
        assertThat(filter.mayMonitor(two, "acme/api", 7L)).isTrue();
        assertThat(filter.refusesNew("acme/api", null, one)).isTrue();
        assertThat(filter.refusesNew("acme/api", 7L, two)).isFalse();
        assertThat(filter.refusesNew("acme/api", 7L)).isFalse();
        assertThat(filter.excludesGitHubId(7L)).isFalse();
        assertThat(filter.isGitHubRepositoryAllowed("acme/api", 7L)).isTrue();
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
