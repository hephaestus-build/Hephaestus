package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.work.integrations.github.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.adapter.ActivityRepositoryWithdrawal;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Several workspaces share the row of one mirrored repository. The last one that stops using it erases it, also when
 * two stop at the same time and neither transaction sees the other's removal yet.
 */
class SharedRepositoryRemovalIntegrationTest extends BaseIntegrationTest {
    private static final Duration PATIENCE = Duration.ofSeconds(20);

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private RestoredRepositoryRemovals recovery;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private UnusedRepositories unusedRepositories;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private record Tenant(long installationId, long workspaceId) {}

    private record Mirror(Repository repository, long issueId, long commitId) {
        long id() {
            return Objects.requireNonNull(repository.getId());
        }

        RepositoryRemoval removal() {
            return new RepositoryRemoval(repository.getNativeId(), repository.getNameWithOwner());
        }
    }

    @Test
    void shouldKeepOneItemOfARepositoryThatTwoConnectionsRead(
            @Autowired ItemIndexService index, @Autowired ActivityRepositoryWithdrawal withdrawal) {
        var repo = mirror();
        long workspace = tenantMonitoring(repo).workspaceId();
        long first = WorkspaceTestFixtures.sourceId(workspace);
        long second = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
            SELECT workspace_id,kind,gen_random_uuid()::text,'ACTIVE','{"mode":"GITHUB_PAT"}',server_url,origin
            FROM connection WHERE workspace_id=? AND id=? RETURNING id
            """, Long.class, workspace, first));
        importWithEvidence(workspace, first, repo.id());
        var item = index.findSource(workspace, "scm.repository", repo.id()).orElseThrow();
        assertThat(index.importRoot(new ItemRegistration(workspace, ScmItemEvents.REPOSITORY, repo.id(), null), second))
                .isEqualTo(item);
        assertThat(index.findSource(workspace, "scm.repository", repo.id())).contains(item);

        jdbc.update("""
            INSERT INTO activity_event(id,workspace_id,connection_id,repository_id,event_key,event_type,occurred_at)
            SELECT gen_random_uuid(),?,?,?,'first','ISSUE_CREATED',now()
            UNION ALL SELECT gen_random_uuid(),?,?,?,'second','ISSUE_CREATED',now()
            """, workspace, first, repo.id(), workspace, second, repo.id());
        transactions.executeWithoutResult(status -> withdrawal.onWithdrawn(
                new RepositoryWithdrawnFromWorkspaceEvent(workspace, first, List.of(repo.id()))));
        assertThat(activity(workspace)).containsExactly("second");
        transactions.executeWithoutResult(status ->
                withdrawal.onWithdrawn(new RepositoryWithdrawnFromWorkspaceEvent(workspace, List.of(repo.id()))));
        assertThat(activity(workspace)).isEmpty();
    }

    @Test
    void erasureKeepsReusedNativeIdsAndStoppedProjectsOnTheirOwnConnection() {
        var current = mirror();
        var stopped = mirror();
        long workspaceId = tenantMonitoring(current).workspaceId();
        long active = WorkspaceTestFixtures.sourceId(workspaceId);
        String url = "https://retired-" + UUID.randomUUID() + ".example.test";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, url));
        long ended = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin)
            VALUES (?,'GITHUB',gen_random_uuid()::text,'DISCONNECTED','{"mode":"GITHUB_PAT"}',?,?) RETURNING id
            """, Long.class, workspaceId, url, url));
        long retired = Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO github.repository(provider_id,native_id,name,name_with_owner,html_url,is_private,is_archived,is_disabled,visibility)
                VALUES (?,?,'retired','old/retired',?,true,false,false,'PRIVATE') RETURNING id
                """, Long.class, provider.getId(), current.repository().getNativeId(), url + "/old/retired"));
        jdbc.update(
                """
                INSERT INTO github.connected_repository(workspace_id,connection_id,provider_id,native_id,name_with_owner,generated_paths)
                VALUES (?,?,?,?,'before/rename','[]')
                """, workspaceId, ended, provider.getId(), current.repository().getNativeId());
        long keptItem = importWithEvidence(workspaceId, active, stopped.id());
        long oldItem = importWithEvidence(workspaceId, ended, retired);
        long keptTeam = linkedTeam(workspaceId, active, current.repository().getProviderId());
        long oldTeam = linkedTeam(workspaceId, ended, Objects.requireNonNull(provider.getId()));
        jdbc.update("""
            INSERT INTO activity_event(id,workspace_id,connection_id,repository_id,event_key,event_type,occurred_at)
            SELECT gen_random_uuid(),?,c,r,k,'ISSUE_CREATED',now() FROM (VALUES
                (?::bigint,?::bigint,'old'),(?,NULL,'old-gone'),(?,?,'kept'),(?,NULL,'kept-gone'),
                (NULL,NULL,'unknown')) a(c,r,k)
            """, workspaceId, ended, retired, ended, active, stopped.id(), active);

        assertThat(eraser.repositoryIds(workspaceId, ended)).containsExactly(retired);
        assertThat(eraser.repositoryIds(workspaceId, active)).containsExactlyInAnyOrder(current.id(), stopped.id());
        assertThat(eraser.repositoryIds(workspaceId, null))
                .containsExactlyInAnyOrder(current.id(), stopped.id(), retired);

        var ref = new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, ended);
        for (int attempt = 0; attempt < 2; attempt++) {
            transactions.executeWithoutResult(status -> {
                assertThat(workspaceLocks.lock(workspaceId)).isPresent();
                eraser.hold(ref);
                context.exclude(List.of(workspaceId));
                eraser.erase(ref);
            });
            assertThat(repositories.existsById(retired)).isFalse();
            assertThat(eraser.repositoryIds(workspaceId, null)).containsExactlyInAnyOrder(current.id(), stopped.id());
            assertThat(activity(workspaceId)).containsExactlyInAnyOrder("kept", "kept-gone", "unknown");
            assertThat(evidence(workspaceId, oldItem)).isEqualTo("ERASED");
            assertThat(evidence(workspaceId, keptItem)).isEqualTo("true");
            assertThat(teams(oldTeam, keptTeam)).containsExactly(keptTeam);
        }

        eraser.eraseWorkspaceScmMirror(workspaceId);

        assertThat(activity(workspaceId)).isEmpty();
        assertThat(evidence(workspaceId, keptItem)).isEqualTo("ERASED");
        assertThat(teams(oldTeam, keptTeam)).isEmpty();
        assertErased(current);
        assertErased(stopped);
    }

    private long importWithEvidence(long workspaceId, long connectionId, long repositoryId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("""
            WITH root AS (
                INSERT INTO item(workspace_id,source_tool,kind,source_id)
                VALUES (?,'GITHUB','scm.repository',?) RETURNING workspace_id,id,source_id
            ), connected AS (
                INSERT INTO item_connection(item_id,workspace_id,connection_id,source_tool)
                SELECT id,workspace_id,?,'GITHUB' FROM root
            ), imported AS (
                INSERT INTO item(workspace_id,source_tool,kind,parent_id,source_id)
                SELECT workspace_id,'GITHUB','scm.issue',id,source_id FROM root RETURNING workspace_id,id
            )
            INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,item_version,evidence)
            SELECT gen_random_uuid(),workspace_id,id,'scm.issue.updated',now(),'SYNC','v1','{"copy":true}'
            FROM imported RETURNING item_id
            """, Long.class, workspaceId, repositoryId, connectionId));
    }

    private long linkedTeam(long workspaceId, long connectionId, long providerId) {
        long organizationId = Objects.requireNonNull(
                jdbc.queryForObject("""
                    INSERT INTO github.organization(provider_id,native_id,login) VALUES (?,?,?) RETURNING id
                    """, Long.class, providerId, randomId(), "org-" + UUID.randomUUID()));
        WorkspaceTestFixtures.inWorkspace(
                jdbc, workspaceId, bound -> bound.update("""
                    INSERT INTO github.workspace_organization(workspace_id,connection_id,organization_id) VALUES (?,?,?)
                    """, workspaceId, connectionId, organizationId));
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO github.team(provider_id,native_id,organization_id,name,slug) VALUES (?,?,?,'dev',?) RETURNING id
                """, Long.class, providerId, randomId(), organizationId, "dev-" + UUID.randomUUID()));
    }

    private List<@Nullable Long> teams(long oldTeam, long keptTeam) {
        return jdbc.queryForList("SELECT id FROM github.team WHERE id IN (?,?)", Long.class, oldTeam, keptTeam);
    }

    private List<@Nullable String> activity(long workspaceId) {
        return jdbc.queryForList(
                "SELECT event_key FROM activity_event WHERE workspace_id=?", String.class, workspaceId);
    }

    private String evidence(long workspaceId, long itemId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
            SELECT coalesce(evidence->>'unretained',evidence->>'copy') FROM item_event WHERE workspace_id=? AND item_id=?
            """, String.class, workspaceId, itemId));
    }

    @Test
    void shouldEraseTheRepositoryWhenTheLastTwoWorkspacesStopMonitoringItAtTheSameTime() throws Exception {
        Mirror mirror = mirror();
        Tenant first = tenantMonitoring(mirror);
        Tenant second = tenantMonitoring(mirror);

        removeAtTheSameTime(() -> remove(first, mirror), () -> remove(second, mirror));

        assertErased(mirror);
    }

    @Test
    void shouldEraseTheRepositoryWhenTheLastTwoWorkspacesAreErasedAtTheSameTime() throws Exception {
        Mirror mirror = mirror();
        Tenant first = tenantMonitoring(mirror);
        Tenant second = tenantMonitoring(mirror);

        removeAtTheSameTime(
                () -> eraser.eraseWorkspaceScmMirror(first.workspaceId()),
                () -> eraser.eraseWorkspaceScmMirror(second.workspaceId()));

        assertErased(mirror);
    }

    @Test
    void shouldEraseTheRepositoryWhenOneWorkspaceIsErasedWhileTheOtherStopsMonitoringIt() throws Exception {
        Mirror mirror = mirror();
        Tenant erased = tenantMonitoring(mirror);
        Tenant stopping = tenantMonitoring(mirror);

        removeAtTheSameTime(() -> eraser.eraseWorkspaceScmMirror(erased.workspaceId()), () -> remove(stopping, mirror));

        assertErased(mirror);
    }

    @Test
    void shouldKeepTheRepositoryWhenAThirdWorkspaceStillMonitorsIt() throws Exception {
        Mirror mirror = mirror();
        Tenant first = tenantMonitoring(mirror);
        Tenant second = tenantMonitoring(mirror);
        Tenant keeping = tenantMonitoring(mirror);

        removeAtTheSameTime(() -> remove(first, mirror), () -> remove(second, mirror));

        assertThat(repositories.findById(mirror.id())).isPresent();
        assertThat(issues.existsById(mirror.issueId())).isTrue();
        assertThat(commits.existsById(mirror.commitId())).isTrue();
        assertThat(repositories.isMonitored(keeping.workspaceId(), mirror.id())).isTrue();
    }

    /** A project can move before its shared row records the new path. Only its provider's id names it until then. */
    @Test
    void shouldKeepAMovedRepositoryUntilTheWorkspaceThatMonitorsItsNewPathStops() {
        Mirror mirror = mirror();
        Tenant leaving = tenantMonitoring(mirror);
        Tenant keeping = tenantMonitoring(mirror);
        var moved = monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                        keeping.workspaceId(),
                        WorkspaceTestFixtures.sourceId(keeping.workspaceId()),
                        mirror.repository().getNativeId())
                .orElseThrow();
        moved.setNameWithOwner("new-org/" + mirror.repository().getName());
        monitors.saveAndFlush(moved);

        remove(leaving, mirror);

        assertThat(repositories.findById(mirror.id())).isPresent();
        assertThat(issues.existsById(mirror.issueId())).isTrue();

        remove(keeping, mirror);

        assertErased(mirror);
    }

    /** A removal that looked for the repository by its old path would leave the index item of the workspace. */
    @ParameterizedTest
    @EnumSource
    void shouldUnindexAMovedRepositoryInEachWayThatAMonitorIsRemoved(MonitorRemoval way) {
        Mirror mirror = mirror();
        Tenant tenant = tenantMonitoring(mirror);
        transactions.executeWithoutResult(status -> events.publishEvent(new RepositoryMonitoringChangedEvent(
                tenant.workspaceId(), WorkspaceTestFixtures.sourceId(tenant.workspaceId()), List.of(mirror.id()))));
        assertThat(isIndexed(mirror)).isTrue();
        var moved = monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                        tenant.workspaceId(),
                        WorkspaceTestFixtures.sourceId(tenant.workspaceId()),
                        mirror.repository().getNativeId())
                .orElseThrow();
        moved.setNameWithOwner("new-org/" + mirror.repository().getName());
        monitors.saveAndFlush(moved);

        switch (way) {
            case PROVIDER_REPORT -> remove(tenant, mirror);
            case SYNC -> syncTargets.removeSyncTarget(moved.getId());
            case RECOVERY -> recovery.removeMonitorAgain(tenant.workspaceId(), moved.getId());
        }

        assertThat(monitors.findByWorkspaceId(tenant.workspaceId())).isEmpty();
        assertThat(isIndexed(mirror)).isFalse();
    }

    private boolean isIndexed(Mirror mirror) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM item WHERE kind = 'scm.repository' AND source_id = ? AND removed_at IS NULL)",
                Boolean.class,
                mirror.id()));
    }

    private enum MonitorRemoval {
        PROVIDER_REPORT,
        SYNC,
        RECOVERY
    }

    /**
     * The gate holds the lower repository, so both removals wait for it. A removal that locked in the order of its
     * list would hold the higher repository by then, and the other one would wait for that one after the gate opens.
     */
    @Test
    void shouldEraseBothRepositoriesWhenTwoWorkspacesListThemInOppositeOrder() throws Exception {
        Mirror one = mirror();
        Mirror other = mirror();
        Mirror lower = one.id() < other.id() ? one : other;
        Mirror higher = one.id() < other.id() ? other : one;
        Tenant ascending = tenantMonitoring(lower, higher);
        Tenant descending = tenantMonitoring(lower, higher);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var gate = HeldTransaction.holdIn(
                    transactions, jdbc, () -> unusedRepositories.lockForRemoval(List.of(lower.id())));
            var first = CompletableFuture.runAsync(() -> remove(ascending, lower, higher), executor);
            await().atMost(PATIENCE).until(() -> gate.blockedStatements().size() == 1);
            var second = CompletableFuture.runAsync(() -> remove(descending, higher, lower), executor);
            await().atMost(PATIENCE).until(() -> gate.blockedStatements().size() == 2);

            gate.commitAfter(second);

            first.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            second.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        }

        assertErased(lower);
        assertErased(higher);
    }

    /**
     * The removal holds the workspace and asks for the connection only after the disconnect waits. A disconnect that
     * locked its connection first would hold it by then, and each would wait for the other.
     */
    @Test
    void shouldEndADisconnectThatWaitsForAnInstallationRemovalOfTheSameWorkspace() throws Exception {
        Mirror mirror = mirror();
        Tenant tenant = tenantMonitoring(mirror);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = HeldTransaction.holdIn(
                    transactions,
                    jdbc,
                    () -> assertThat(workspaceLocks.lock(tenant.workspaceId())).isPresent(),
                    () -> remove(tenant, mirror));
            var disconnect = CompletableFuture.runAsync(() -> disconnect(tenant), executor);
            removal.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());
            disconnect.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        }

        assertDisconnected(tenant);
        assertErased(mirror);
    }

    /** The ended connection refuses the removal. Its own erasure, the second step of the disconnect, erases the rows. */
    @Test
    void shouldLeaveTheRepositoryToTheErasureWhenTheConnectionEndsBeforeItsRemoval() throws Exception {
        Mirror mirror = mirror();
        Tenant tenant = tenantMonitoring(mirror);

        removeAtTheSameTime(() -> disconnect(tenant), () -> remove(tenant, mirror));

        assertDisconnected(tenant);
        assertThat(repositories.findById(mirror.id())).isPresent();

        assertThat(eraseDue(tenant)).isEqualTo(ConnectionErasures.Outcome.DONE);

        assertErased(mirror);
    }

    @Test
    void shouldEraseTheRepositoryWhenTheLastTwoWorkspacesEraseTheirEndedConnectionsAtTheSameTime() throws Exception {
        Mirror mirror = mirror();
        Tenant first = tenantMonitoring(mirror);
        Tenant second = tenantMonitoring(mirror);
        disconnect(first);
        disconnect(second);

        removeAtTheSameTime(() -> eraseDue(first), () -> eraseDue(second));

        assertErased(mirror);
    }

    /** The first removal commits only once the second one waits for it, or has finished without a wait. */
    private void removeAtTheSameTime(Runnable first, Runnable second) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var held = HeldTransaction.holdIn(transactions, jdbc, first);
            var following = CompletableFuture.runAsync(second, executor);
            held.commitAfter(following);
            following.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        }
    }

    private void remove(Tenant tenant, Mirror... mirrors) {
        List<RepositoryRemoval> removals =
                Stream.of(mirrors).map(Mirror::removal).toList();
        transactions.executeWithoutResult(
                status -> monitorService.removeRepositoryMonitorsForInstallation(tenant.installationId(), removals));
    }

    private void disconnect(Tenant tenant) {
        connectionLifecycle.disconnect(
                connections.findByWorkspaceId(tenant.workspaceId()).getFirst(),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategy);
    }

    private ConnectionErasures.Outcome eraseDue(Tenant tenant) {
        var connection = connections.findByWorkspaceId(tenant.workspaceId()).getFirst();
        return erasures.eraseDue(tenant.workspaceId(), Objects.requireNonNull(connection.getId()));
    }

    private void assertDisconnected(Tenant tenant) {
        assertThat(connections.findByWorkspaceId(tenant.workspaceId()))
                .singleElement()
                .satisfies(connection -> assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED));
    }

    private void assertErased(Mirror mirror) {
        assertThat(repositories.findById(mirror.id())).isEmpty();
        assertThat(issues.existsById(mirror.issueId())).isFalse();
        assertThat(commits.existsById(mirror.commitId())).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM commit_identity_resolution WHERE commit_id = ?",
                        Long.class,
                        mirror.commitId()))
                .isZero();
    }

    private Tenant tenantMonitoring(Mirror... mirrors) {
        long installationId = randomId();
        String slug = "shared-" + UUID.randomUUID();
        Workspace workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, slug)
                        .withSlug(slug),
                installationId);
        for (Mirror mirror : mirrors) {
            monitors.saveAndFlush(connectedRepository(
                    workspace,
                    mirror.repository().getNameWithOwner(),
                    mirror.repository().getNativeId()));
        }
        return new Tenant(installationId, Objects.requireNonNull(workspace.getId()));
    }

    private Mirror mirror() {
        IdentityProvider gitHub = IdentityProviderFixtures.gitHub(providers);
        String name = "repo-" + UUID.randomUUID();
        var repository = new Repository();
        repository.setNativeId(randomId());
        repository.setProviderId(Objects.requireNonNull(gitHub.getId()));
        repository.setName(name);
        repository.setNameWithOwner("shared-org/" + name);
        repository.setHtmlUrl("https://github.com/shared-org/" + name);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);

        var issue = new Issue();
        issue.setNativeId(randomId());
        issue.setProviderId(Objects.requireNonNull(gitHub.getId()));
        issue.setRepository(repository);
        issue.setNumber(1);
        issue.setTitle("Shared issue");
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repository.getHtmlUrl() + "/issues/1");
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue = issues.saveAndFlush(issue);

        long commit = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO git_commit(repository_id, sha, message, authored_at, committed_at, author_email)
            VALUES (?, ?, 'Shared commit', now(), now(), 'waiting@example.test') RETURNING id
            """, Long.class, repository.getId(), "a".repeat(40)));
        // Its email waits for a connection that can ask about it.
        jdbc.update("""
            INSERT INTO commit_identity_resolution(repository_id, commit_id, source, state, attempts)
            VALUES (?, ?, 'AUTHOR', 'PENDING', 0)
            """, repository.getId(), commit);
        return new Mirror(repository, Objects.requireNonNull(issue.getId()), commit);
    }

    private static long randomId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
