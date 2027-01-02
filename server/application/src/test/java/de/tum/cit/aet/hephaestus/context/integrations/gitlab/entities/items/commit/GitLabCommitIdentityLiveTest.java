package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.CommitIdentityResolutionJob;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LiveGitLabTest;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Real GitLab contract and database proof, with disposable provider resources and non-admin connection tokens. */
@LiveGitLabTest
class GitLabCommitIdentityLiveTest extends BaseIntegrationTest {
    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private GitLabServers gitlab;

    @Autowired
    private CommitIdentityResolutionProperties properties;

    @Autowired
    private CommitIdentityResolutionJob job;

    @Autowired
    private GitLabProjectSyncService projects;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProjectRepository projectRows;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private SyncTargetProvider targets;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private CommitRepository commits;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private GitLabUserService gitlabUsers;

    @Autowired
    private GitAccountQuestionRepository resolutions;

    private final List<Long> workspaceIds = new ArrayList<>();
    private final List<Long> repositoryIds = new ArrayList<>();

    record Scope(long workspaceId, long repositoryId, long serverId, long wrongUserId, long monitorId) {}

    @UnboundEntryPoint
    @Test
    void shouldResolveARenamedGitLabUserToItsStableProviderIdentity() throws Exception {
        try (var fixture = new GitLabIdentityFixture(mapper)) {
            fixture.create();
            Scope scope = scope(fixture);
            long captured = capture(scope, fixture.commit("rename.txt"));
            long mirrored = Objects.requireNonNull(gitlabUsers.findOrCreateUser(
                            new GitLabUserLookup(
                                    "gid://gitlab/ProviderUser/" + fixture.userId(),
                                    fixture.username(),
                                    "Identity proof",
                                    null,
                                    null,
                                    fixture.email(),
                                    false),
                            scope.serverId()))
                    .getId();
            fixture.rename();
            seedAndRun(scope);
            long account = author(captured);
            ProviderUser resolved = users.findById(account).orElseThrow();
            assertThat(resolved.getNativeId()).isEqualTo(fixture.userId());
            assertThat(resolved.getLogin()).isEqualTo(fixture.username());
            assertThat(resolved.getId()).isEqualTo(mirrored);
            assertCorrection(scope, captured, account, "RESOLVED");
            assertThat(fixture.version()).isNotBlank();
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldClearTheRemovedEmailAndResolveTheNewEmailToTheSameGitLabAccount() throws Exception {
        try (var fixture = new GitLabIdentityFixture(mapper)) {
            fixture.create();
            Scope scope = scope(fixture);
            long old = capture(scope, fixture.commit("old-email.txt"));
            fixture.changeEmail();
            long current = capture(scope, fixture.commit("new-email.txt"));
            seedAndRun(scope);
            assertThat(new GitActorRows(fixtureRows).account(old, "AUTHOR")).isNull();
            assertCorrection(scope, old, null, "NO_ACCOUNT");
            long account = author(current);
            ProviderUser resolved = users.findById(account).orElseThrow();
            assertThat(resolved.getNativeId()).isEqualTo(fixture.userId());
            assertThat(resolved.getEmail()).isEqualTo(fixture.email());
            assertCorrection(scope, current, account, "RESOLVED");
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldResolveAfterNormalProjectSyncFollowsATransferByStableProjectId() throws Exception {
        try (var fixture = new GitLabIdentityFixture(mapper)) {
            fixture.create();
            Scope scope = scope(fixture);
            long captured = capture(scope, fixture.commit("transfer.txt"));
            fixture.transfer();
            var metadata = observations
                    .capture(
                            scope.workspaceId(),
                            scope.serverId(),
                            WorkspaceTestFixtures.sourceId(scope.workspaceId()),
                            null)
                    .forRepository(fixture.projectId());
            var discovered = projects.fetchProjectById(scope.workspaceId(), fixture.projectId())
                    .orElseThrow();
            Project moved = projects.persistProject(discovered, scope.serverId(), metadata)
                    .orElseThrow();
            assertThat(moved.getId()).isEqualTo(scope.repositoryId());
            assertThat(moved.getNativeId()).isEqualTo(fixture.projectId());
            targets.reconcileSyncTargetIdentity(scope.monitorId(), moved.getNativeId(), moved.getPathWithNamespace());
            assertThat(connected.findById(scope.monitorId()).orElseThrow().getPathWithNamespace())
                    .isEqualTo(fixture.projectPath());
            seedAndRun(scope);
            long account = author(captured);
            assertThat(users.findById(account).orElseThrow().getNativeId()).isEqualTo(fixture.userId());
            assertCorrection(scope, captured, account, "RESOLVED");
        }
    }

    private Scope scope(GitLabIdentityFixture fixture) {
        assertThat(properties.enabled()).isTrue();
        assertThat(gitlab.require(null)).isEqualTo(fixture.server());
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, fixture.server())
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, fixture.server())));
        var workspace = WorkspaceTestFixtures.activeWorkspace(fixture.groupPath());
        workspace.setAccountLogin(fixture.groupPath());
        workspace = workspaces.saveAndFlush(workspace);
        workspaceIds.add(workspace.getId());
        var config = new GitLabConfig(fixture.server(), fixture.groupId(), null);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);

        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(fixture.groupId(), AccountType.ORG, fixture.groupPath(), null));
        connection.setCredentials(new BearerToken(fixture.token(), null), converter);
        connection = connections.saveAndFlush(connection);
        ConnectionFixtures.connect(connectionLifecycle, connection);
        Project project = projects.syncProject(workspace.getId(), fixture.server(), fixture.projectPath())
                .orElseThrow();
        repositoryIds.add(project.getId());
        var monitor = connected.saveAndFlush(ConnectedProjectFixtures.connected(workspace.getId(), project));
        var wrong = new ProviderUser();
        wrong.setServerId(Objects.requireNonNull(provider.getId()));
        wrong.setNativeId(1_000_000_000L + fixture.userId());
        wrong.setLogin("wrong-" + fixture.groupPath());
        wrong.setType(ProviderUser.Type.USER);
        wrong = users.saveAndFlush(wrong);
        return new Scope(
                workspace.getId(),
                project.getId(),
                Objects.requireNonNull(provider.getId()),
                Objects.requireNonNull(wrong.getId()),
                Objects.requireNonNull(monitor.getId()));
    }

    private long capture(Scope scope, GitLabIdentityFixture.Commit commit) {
        String sha = commit.sha();
        Instant now = Instant.now();
        commits.upsertCommit(
                new CommitObservation(
                        scope.repositoryId(),
                        sha,
                        "Identity proof",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(scope.wrongUserId(), commit.authorEmail()),
                        new CommitObservation.Actor(null, commit.committerEmail())),
                0,
                0,
                0,
                now,
                false,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, scope.repositoryId())
                .orElseThrow()
                .getId());
    }

    private void seedAndRun(Scope scope) throws Exception {
        fixtureRows.update("""
                INSERT INTO git.account_question (repository_id,commit_id,actor_id,state,attempts)
                SELECT DISTINCT ON (a.email) ca.repository_id, ca.commit_id, a.id, 'PENDING', 0
                FROM git.actor a JOIN git.commit_actor ca ON ca.actor_id=a.id
                WHERE ca.repository_id=? AND ca.role='AUTHOR' AND a.email<>''
                ORDER BY a.email, ca.commit_id DESC
                """, scope.repositoryId());
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM git.account_question WHERE repository_id=? AND state='PENDING'",
                        Long.class,
                        scope.repositoryId()))
                .isPositive();
        assertThat(resolutions.findPendingRepositories().getFirst().getRepositoryId())
                .isEqualTo(scope.repositoryId());
        ScheduledLocks.free(jdbc, CommitIdentityResolutionJob.class, "run");
        // As on the scheduled path: no ambient transaction or tenant is held by this caller.
        job.run();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM git.account_question WHERE repository_id=? AND state='PENDING'",
                        Long.class,
                        scope.repositoryId()))
                .isZero();
    }

    private long author(long commitId) {
        return Objects.requireNonNull(new GitActorRows(fixtureRows).account(commitId, "AUTHOR"));
    }

    private void assertCorrection(Scope scope, long commitId, @Nullable Long account, String state) {
        assertThat(fixtureRows.queryForObject(
                        "SELECT state FROM git.account_question WHERE repository_id=? AND commit_id=?",
                        String.class,
                        scope.repositoryId(),
                        commitId))
                .isEqualTo(state);
        assertThat(fixtureRows.queryForObject("""
                        SELECT count(*) FROM git.commit_actor ca JOIN git.actor_account old ON old.actor_id=ca.actor_id
                        JOIN git.actor_account current_link ON current_link.actor_id=ca.actor_id AND current_link.until IS NULL
                        WHERE ca.commit_id=? AND ca.role='AUTHOR' AND old.user_id=? AND old.until=current_link.since
                          AND current_link.user_id IS NOT DISTINCT FROM ?
                        """, Long.class, commitId, scope.wrongUserId(), account))
                .isEqualTo(1L);
    }

    @AfterEach
    void removeOnlyThisTestsLocalMirror() {
        for (long id : workspaceIds) {
            purgeIdle(lifecycle, workspaces.findById(id).orElseThrow().getWorkspaceSlug());
        }
        for (long id : repositoryIds) projectRows.deleteById(id);
    }
}
