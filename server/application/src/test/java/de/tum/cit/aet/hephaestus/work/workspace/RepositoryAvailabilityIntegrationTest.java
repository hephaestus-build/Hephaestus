package de.tum.cit.aet.hephaestus.work.workspace;

import static de.tum.cit.aet.hephaestus.testconfig.RepositoryObservationTestFixtures.confirm;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.GitLabProjectProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository.FeatureAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Exercises the persisted policy, including SQL isolation and concurrent recheck reservations. */
class RepositoryAvailabilityIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositorySyncTargets provider;

    @Autowired
    private GitLabProjectProcessor gitLabProjects;

    @Autowired
    private ConnectedRepositories repositories;

    private RepositoryToMonitor monitor(String slug) {
        return monitor(slug, ensureGitHubProvider());
    }

    private RepositoryToMonitor monitor(String slug, IdentityProvider source) {
        var owner = persistUser(slug + "-owner");
        var workspace = createWorkspace(slug, slug, slug, AccountType.ORG, owner);
        connectActivitySource(workspace, source);
        jdbc.update("""
                INSERT INTO repository(provider_id, native_id, name, name_with_owner, html_url,
                    visibility, is_archived, is_disabled, is_private)
                VALUES (?, 123, 'project', 'course/project', 'https://example.test/course/project',
                    'UNKNOWN', false, false, false) ON CONFLICT DO NOTHING
                """, source.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setNameWithOwner("course/project");
        monitor.setNativeId(123L);
        monitor.setIssueBackfillCheckpoint(17);
        return monitors.saveAndFlush(monitor);
    }

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private void lose(long scope, long monitor) {
        var target = monitors.findById(monitor).orElseThrow();
        provider.recordRepositoryLoss(provider.beginReadersProof(
                scope,
                monitor,
                target.getNativeId(),
                Objects.requireNonNull(ensureGitHubProvider().getId())));
    }

    private RepositoryToMonitor reload(RepositoryToMonitor monitor) {
        return monitors.findById(monitor.getId()).orElseThrow();
    }

    @Test
    void shouldKeepTheNewestFeatureAccessAndForgetALevelThatIsNoLongerKnown() {
        monitor("feature-access", ensureGitLabProvider());
        long project = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM repository WHERE native_id = 123", Long.class));
        var first = Instant.parse("2026-12-01T10:00:00Z");

        featureAccess(project, FeatureAccess.ENABLED, first);
        featureAccess(project, FeatureAccess.PRIVATE, first.minusSeconds(60));
        assertThat(jdbc.queryForObject("SELECT issues_access FROM repository WHERE id = ?", String.class, project))
                .as("an answer that was asked for earlier")
                .isEqualTo("ENABLED");

        featureAccess(project, null, first.plusSeconds(60));
        assertThat(jdbc.queryForObject("SELECT issues_access FROM repository WHERE id = ?", String.class, project))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT repository_access FROM repository WHERE id = ?", String.class, project))
                .isEqualTo("PRIVATE");
    }

    private void featureAccess(long project, @Nullable FeatureAccess level, Instant readAt) {
        transactions.executeWithoutResult(status ->
                observations.featureAccess(project, level, FeatureAccess.ENABLED, FeatureAccess.PRIVATE, readAt));
    }

    @Test
    void shouldRecoverWithAFreshGitLabAnswerAfterRejectingAnOverlappingAnswer() {
        var source = ensureGitLabProvider();
        var monitor = monitor("gitlab-recovery", source);
        long scope = monitor.getWorkspaceId();
        long id = monitor.getId();
        long nativeId = monitor.getNativeId();
        long providerId = Objects.requireNonNull(source.getId());
        var project = new GitLabProjectResponse(
                "gid://gitlab/Project/" + nativeId,
                monitor.getNameWithOwner(),
                "project",
                source.getServerUrl() + "/" + monitor.getNameWithOwner(),
                null,
                "private",
                false,
                null,
                null,
                null,
                null);
        var stale = provider.beginReadersProof(scope, id, nativeId, providerId);
        provider.recordRepositoryLoss(stale);
        var lost = reload(monitor);

        assertThat(gitLabProjects.processGraphQlResponse(project, null, providerId, stale))
                .isNotNull();
        var afterStale = reload(monitor);
        assertThat(afterStale.getUnavailableSince()).isEqualTo(lost.getUnavailableSince());
        assertThat(afterStale.getUnavailableRetryAt()).isEqualTo(lost.getUnavailableRetryAt());
        assertThat(afterStale.getRepositoryVisibilityConfirmedAt()).isNull();

        var fresh = provider.beginReadersProof(scope, id, nativeId, providerId);
        assertThat(gitLabProjects.processGraphQlResponse(project, null, providerId, fresh))
                .isNotNull();
        var recovered = reload(monitor);
        assertThat(recovered.getUnavailableSince()).isNull();
        assertThat(recovered.getUnavailableRetryAt()).isNull();
        assertThat(recovered.getRepositoryVisibilityConfirmedAt()).isNull();
    }

    @Test
    void shouldRetryOnceThenWaitOneDayWhenRepositoryRemainsUnavailable() {
        var monitor = monitor("unavailable");
        long scope = monitor.getWorkspaceId();
        long id = monitor.getId();
        assertThat(provider.deferUnavailableRepository(scope, id)).isFalse();
        lose(scope, id);
        assertThat(reload(monitor).getSyncErrorSummary()).isEqualTo("Repository not found or not accessible");
        assertThat(provider.deferUnavailableRepository(scope, id)).isFalse();
        lose(scope, id);
        var retryAt = Objects.requireNonNull(reload(monitor).getUnavailableRetryAt());
        assertThat(retryAt).isAfter(Instant.now().plus(Duration.ofHours(23)));
        assertThat(provider.deferUnavailableRepository(scope, id)).isTrue();
        assertThat(reload(monitor).getIssueBackfillCheckpoint()).isEqualTo(17);
    }

    @Test
    void shouldPermitOnlyOneDailyRecheckWhenTwoPassesCompete() {
        var monitor = monitor("concurrent");
        long scope = monitor.getWorkspaceId();
        long id = monitor.getId();
        lose(scope, id);
        lose(scope, id);
        jdbc.update(
                "UPDATE repository_to_monitor SET unavailable_retry_at = statement_timestamp()"
                        + " - interval '1 second' WHERE workspace_id = ? AND id = ?",
                scope,
                id);
        var first = CompletableFuture.supplyAsync(() -> provider.deferUnavailableRepository(scope, id));
        var second = CompletableFuture.supplyAsync(() -> provider.deferUnavailableRepository(scope, id));
        assertThat(List.of(first.join(), second.join())).containsExactlyInAnyOrder(false, true);
    }

    @Test
    void shouldKeepOtherWorkspaceUnchangedWhenAdminRechecksOrRepositoryRecovers() {
        var first = monitor("first");
        var second = monitor("second");
        long scope = first.getWorkspaceId();
        long otherScope = second.getWorkspaceId();
        lose(scope, first.getId());
        lose(scope, first.getId());
        lose(otherScope, second.getId());
        lose(otherScope, second.getId());
        provider.recheckUnavailableRepositories(scope);
        assertThat(provider.deferUnavailableRepository(scope, first.getId())).isFalse();
        assertThat(provider.deferUnavailableRepository(otherScope, second.getId()))
                .isTrue();
        long gitHubId = Objects.requireNonNull(ensureGitHubProvider().getId());
        confirm(observations, provider.beginReadersProof(scope, second.getId(), second.getNativeId(), gitHubId), true);
        assertThat(provider.isRepositoryUnavailable(otherScope, second.getId())).isTrue();
        confirm(observations, provider.beginReadersProof(scope, first.getId(), first.getNativeId(), gitHubId), true);
        assertThat(reload(first).getUnavailableSince()).isNull();
        assertThat(reload(first).getUnavailableRetryAt()).isNull();
        assertThat(reload(first).getSyncErrorSummary()).isNull();
        assertThat(reload(first).getNativeId()).isEqualTo(123L);
        assertThat(reload(first).getIssueBackfillCheckpoint()).isEqualTo(17);
        assertThat(provider.isRepositoryUnavailable(otherScope, second.getId())).isTrue();
    }

    @Test
    void shouldPreserveAvailabilityWhenAnOlderMonitorEntityIsEdited() {
        var monitor = monitor("stale-edit");
        long scope = monitor.getWorkspaceId();
        lose(scope, monitor.getId());
        lose(scope, monitor.getId());
        var unavailable = reload(monitor);
        monitor.setNameWithOwner("course/renamed");
        monitors.saveAndFlush(monitor);
        var edited = reload(monitor);
        assertThat(edited.getNameWithOwner()).isEqualTo("course/renamed");
        assertThat(edited.getUnavailableSince()).isEqualTo(unavailable.getUnavailableSince());
        assertThat(edited.getUnavailableRetryAt()).isEqualTo(unavailable.getUnavailableRetryAt());
        assertThat(provider.deferUnavailableRepository(scope, monitor.getId())).isTrue();
    }

    @Test
    void shouldKeepNormalRetriesWhenDailyRecheckHasTransientFailure() {
        var monitor = monitor("transient");
        long scope = monitor.getWorkspaceId();
        lose(scope, monitor.getId());
        assertThat(provider.deferUnavailableRepository(scope, monitor.getId())).isFalse();
        provider.retryUnavailableRepository(scope, monitor.getId());
        assertThat(provider.deferUnavailableRepository(scope, monitor.getId())).isFalse();
        assertThat(provider.isRepositoryUnavailable(scope, monitor.getId())).isTrue();
    }

    @Test
    void shouldGiveConnectionsNothingForAWorkspaceThatFollowsNoRepository() {
        var followed = monitor("follows");
        var empty = createWorkspace("empty", "empty", "empty", AccountType.ORG, persistUser("empty-owner"));

        assertThat(repositories.followedIds(empty.getId(), followed.getConnectionId()))
                .isEmpty();
        assertThat(repositories.reachableIds(empty.getId(), followed.getConnectionId()))
                .isEmpty();
        assertThat(repositories.names(empty.getId(), followed.getConnectionId(), Set.of(123L)))
                .isEmpty();
        assertThat(repositories.workspacesFollowing("course/project")).doesNotContain(empty.getId());
    }

    @Test
    void shouldAskConnectionsToReachOnlyTheRepositoriesThatTheProviderStillHas() {
        var missing = monitor("missing");
        var workspace = workspaces.findById(missing.getWorkspaceId()).orElseThrow();
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, "course/another", 456L));
        long scope = workspace.getId();
        lose(scope, missing.getId());
        lose(scope, missing.getId());

        assertThat(repositories.reachableIds(scope, missing.getConnectionId())).containsExactly(456L);
        assertThat(repositories.followedIds(scope, missing.getConnectionId())).containsExactlyInAnyOrder(123L, 456L);
        assertThat(repositories.names(scope, missing.getConnectionId(), Set.of(456L, 123L, 789L)))
                .containsExactly("course/another", "course/project");
        assertThat(repositories.names(scope, missing.getConnectionId(), Set.of(123L)))
                .containsExactly("course/project");
        assertThat(repositories.workspacesFollowing("course/project")).containsExactly(scope);
    }

    /** An event of one repository reaches each workspace that follows it. Admission decides later about a paused one. */
    @Test
    void shouldNameEachWorkspaceThatFollowsTheRepositoryUntilItStops() {
        var first = monitor("first");
        var second = monitor("second");
        long active = first.getWorkspaceId();
        long paused = second.getWorkspaceId();
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", paused);

        for (int call = 0; call < 2; call++) {
            assertThat(repositories.workspacesFollowing("course/project")).containsExactly(active, paused);
            assertThat(repositories.workspacesFollowing("Course/Project")).isEmpty();
            assertThat(repositories.followedIds(paused, second.getConnectionId()))
                    .containsExactly(123L);
        }

        monitors.deleteById(first.getId());
        assertThat(repositories.workspacesFollowing("course/project")).containsExactly(paused);
        assertThat(repositories.followedIds(active, first.getConnectionId())).isEmpty();
        assertThat(repositories.reachableIds(active, first.getConnectionId())).isEmpty();
        assertThat(repositories.names(active, first.getConnectionId(), Set.of(123L)))
                .isEmpty();
        assertThat(repositories.followedIds(paused, second.getConnectionId())).containsExactly(123L);
    }
}
