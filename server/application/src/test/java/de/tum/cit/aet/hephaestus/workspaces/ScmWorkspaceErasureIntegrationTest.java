package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ProvisioningListener;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.integration.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitMirrorRetention;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.github.connect.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.integration.scm.github.workspace.GitHubWorkspaceProvisioningAdapter;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.connect.GitLabConnectionStrategy;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.adapter.ScmWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integration.core.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class ScmWorkspaceErasureIntegrationTest extends BaseIntegrationTest {

    @TempDir
    private Path mirrorRoot;

    private static final String SHARED_REPO = "acme/shared";
    private static final String EXCLUSIVE_REPO = "acme/exclusive";

    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private SlackThreadRepository slackThreadRepository;

    @Autowired
    private SyncJobRepository syncJobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ScmWorkspacePurgeAdapter scmWorkspacePurgeAdapter;

    @Autowired
    private GitHubConnectionStrategy githubConnectionStrategy;

    @Autowired
    private GitLabConnectionStrategy gitlabConnectionStrategy;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private OrganizationMembershipRepository organizationMembershipRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GitHubWorkspaceProvisioningAdapter provisioningAdapter;

    private IdentityProvider gitProvider;
    private Workspace tenantA;
    private Workspace tenantB;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("each role removes only the departing workspace's mirrors after repository removal or uninstall")
    void shouldRemoveOnlyTheDepartingWorkspacesMirrorsOnEveryRoleWhenItsRepositoryLeaves(boolean purge)
            throws Exception {
        long repositoryId = repositoryRepository
                .findByNameWithOwner(SHARED_REPO)
                .orElseThrow()
                .getId();
        long departingWorkspace = Objects.requireNonNull(tenantA.getId());
        long keepingWorkspace = Objects.requireNonNull(tenantB.getId());
        assertThat(repositoryRepository.isMonitored(keepingWorkspace, repositoryId))
                .isTrue();
        Path departing = localMirror(departingWorkspace, repositoryId);
        Path kept = localMirror(keepingWorkspace, repositoryId);
        // The server and each worker hold their own mirror root.
        List<Path> roots = List.of(mirrorRoot.resolve("server"), mirrorRoot.resolve("worker"));
        for (Path root : roots) {
            Files.createDirectories(root.resolve(departing));
            Files.createDirectories(root.resolve(kept));
            Files.writeString(root.resolve(departing).resolve("objects"), "departing workspace");
            Files.writeString(root.resolve(kept).resolve("objects"), "keeping workspace");
        }

        var monitorId = jdbcTemplate.queryForObject(
                "SELECT id FROM repository_to_monitor WHERE workspace_id=? AND native_id=9001",
                Long.class,
                departingWorkspace);
        // An uninstall purges the workspace.
        if (purge) provisioningAdapter.onInstallationDeleted(5001L);
        else
            provisioningAdapter.onRepositoriesRemoved(
                    5001L, List.of(new ProvisioningListener.RepositoryRemoval(9001L, SHARED_REPO)));

        if (!purge) {
            assertThat(jdbcTemplate.queryForList(
                            "SELECT refs->>'monitorId' FROM privacy_journal WHERE kind='REPOSITORY_REMOVED'"
                                    + " AND refs->>'workspaceId'=?",
                            String.class,
                            Long.toString(departingWorkspace)))
                    .containsExactly(Objects.requireNonNull(monitorId).toString());
        }

        for (Path root : roots) {
            var properties = new GitRepositoryProperties(true, 1, 1024, 1L << 40);
            var locks = new GitRepositoryLockManager();
            var layout = new FabricLayout(root.toString());
            var retention = new GitMirrorRetention(
                    new GitRepositoryManager(
                            properties, locks, layout, GitTransportFixtures.guarded(), new SimpleMeterRegistry()),
                    locks,
                    layout,
                    repositoryRepository,
                    properties,
                    new SimpleMeterRegistry());
            assertThat(retention.removeUnretainedMirrors()).isEqualTo(1);
            assertThat(retention.removeUnretainedMirrors())
                    .as("a retry finds nothing left")
                    .isZero();
            assertThat(root.resolve(departing)).doesNotExist();
            assertThat(root.resolve(kept).resolve("objects")).hasContent("keeping workspace");
        }
        assertThat(repositoryRepository.findById(repositoryId)).isPresent();
    }

    @Test
    @DisplayName("a workspace that still keeps a repository's synced work keeps its mirror without a monitor")
    void shouldKeepTheMirrorOfAStoppedProjectUntilItsSyncedWorkIsRemoved() throws Exception {
        long repositoryId = repositoryRepository
                .findByNameWithOwner(EXCLUSIVE_REPO)
                .orElseThrow()
                .getId();
        long workspaceId = Objects.requireNonNull(tenantA.getId());
        Path mirror = mirrorRoot.resolve(localMirror(workspaceId, repositoryId));
        Files.createDirectories(mirror);
        Long item = jdbcTemplate.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.repository',?,now()) RETURNING id",
                Long.class,
                workspaceId,
                repositoryId);
        repositoryToMonitorRepository.deleteAllByWorkspaceId(workspaceId);
        var properties = new GitRepositoryProperties(true, 1, 1024, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(mirrorRoot.toString());
        var retention = new GitMirrorRetention(
                new GitRepositoryManager(
                        properties, locks, layout, GitTransportFixtures.guarded(), new SimpleMeterRegistry()),
                locks,
                layout,
                repositoryRepository,
                properties,
                new SimpleMeterRegistry());

        assertThat(retention.removeUnretainedMirrors()).isZero();
        assertThat(mirror).isDirectory();

        jdbcTemplate.update("UPDATE item SET removed_at=now() WHERE id=?", item);
        assertThat(retention.removeUnretainedMirrors()).isEqualTo(1);
        assertThat(mirror).doesNotExist();
    }

    private static Path localMirror(long workspaceId, long repositoryId) {
        return Path.of("mirrors", Long.toString(workspaceId), repositoryId + ".git");
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();

        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        tenantA = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.installationWorkspace(5001L, "acme").withSlug("tenant-a"),
                5001L);
        tenantB = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.installationWorkspace(5002L, "acme").withSlug("tenant-b"),
                5002L);

        Repository shared = persistRepository(9001L, SHARED_REPO);
        Repository exclusive = persistRepository(9002L, EXCLUSIVE_REPO);
        persistIssue(shared, 1, "shared issue");
        persistIssue(exclusive, 1, "exclusive issue");

        // Both tenants monitor the shared repo; only tenant A monitors the exclusive one.
        persistMonitor(tenantA, shared);
        persistMonitor(tenantB, shared);
        persistMonitor(tenantA, exclusive);
    }

    @Test
    @DisplayName("erasing one tenant leaves a co-monitored repository and its issues fully intact")
    void erase_isCrossTenantSafe() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();
        assertThat(issueRepository.findAll())
                .singleElement()
                .extracting(Issue::getTitle)
                .isEqualTo("shared issue");
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .singleElement()
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .isEqualTo(SHARED_REPO);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
    }

    @Test
    @DisplayName("erasing the last tenant drops the previously shared repository and its cascade")
    void erase_ofLastMonitoringTenant_dropsTheSharedRepositoryToo() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        eraser.eraseWorkspaceScmMirror(tenantB.getId());

        assertThat(repositoryRepository.count()).isZero();
        assertThat(issueRepository.count()).isZero();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("erasure is idempotent: a second run deletes nothing and throws nothing")
    void erase_isIdempotent() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        long repositoriesAfterFirst = repositoryRepository.count();

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(repositoryRepository.count()).isEqualTo(repositoriesAfterFirst);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("erasure is surgical: another integration's rows and the retained sync history both" + " survive")
    void erase_leavesOtherIntegrationsAndRetainedHistoryAlone() {
        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C123");
        slackThread.setSlackThreadTs("1700000000.000100");
        slackThread.setCreatedAt(Instant.now());
        slackThreadRepository.save(slackThread);

        SyncJob syncJob = new SyncJob();
        syncJob.setWorkspace(tenantA);
        syncJob.setConnection(
                connectionRepository.findByWorkspaceId(tenantA.getId()).getFirst());
        syncJob.setKind(IntegrationKind.GITHUB);
        syncJob.setType(SyncJobType.INITIAL);
        syncJob.setTrigger(SyncJobTrigger.MANUAL);
        syncJob.setStatus(SyncJobStatus.SUCCEEDED);
        syncJob.setCreatedAt(Instant.now());
        syncJobRepository.save(syncJob);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        // Slack is erased by its own eraser on its own disconnect — an SCM disconnect must not
        // reach it.
        // Counted through JDBC: slack_thread is workspace-scoped, so an unscoped JPA count() would
        // be
        // rejected by the tenancy statement inspector.
        assertThat(countRows("slack_thread")).isEqualTo(1);
        // sync_job is retained: operational audit carries no mirrored third-party content.
        assertThat(countRows("sync_job")).isEqualTo(1);
    }

    @Test
    @DisplayName("purge and GitHub disconnect erase the same rows")
    void bothTriggers_eraseTheSameRowSet() {
        // Trigger B — workspace purge via the adapter.
        assertThat(scmWorkspacePurgeAdapter.getOrder()).isEqualTo(-200);
        scmWorkspacePurgeAdapter.deleteWorkspaceData(tenantA.getId());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();

        // Trigger A — the GitHub disconnect's local erase.
        githubConnectionStrategy.eraseLocalData(new IntegrationRef(IntegrationKind.GITHUB, tenantB.getId(), "5002"));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .isEmpty();
        assertThat(repositoryRepository.count()).isZero();
        assertThat(issueRepository.count()).isZero();
    }

    @Test
    @DisplayName("GitLab disconnect erases the mirror too — its only erase trigger")
    void gitlabDisconnect_erasesTheMirror() {
        gitlabConnectionStrategy.eraseLocalData(new IntegrationRef(IntegrationKind.GITLAB, tenantA.getId(), "group-1"));

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        // Still cross-tenant safe on the GitLab path.
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();
    }

    // Workspace organization ownership is unique; an organization cannot be shared by two workspaces.
    @Test
    @DisplayName("disconnect erases the org-tier mirror and releases the organization for re-binding")
    void erase_releasesTheOrganizationAndErasesItsOrgTierMirror() {
        Organization organization = persistOrganization(4242L, "acme");
        bindOrganization(tenantA, organization);
        persistTeam(organization, 7101L, "backend");
        organizationMembershipRepository.upsertMembership(
                organization.getId(), persistUser(8101L, "acme-member").getId(), OrganizationMemberRole.MEMBER);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(teamsFor(organization)).isEmpty();
        assertThat(organizationMembershipRepository.findByOrganizationId(organization.getId()))
                .isEmpty();

        // Read the FK column directly: Workspace.organization is LAZY, so asserting on the entity
        // getter outside a session reports a proxy-initialization error instead of the real diff.
        assertThat(organizationIdOf(tenantA)).isNull();

        // The Organization identity row itself is global and survives — never deleted.
        assertThat(organizationRepository.findById(organization.getId())).isPresent();

        bindOrganization(tenantB, organization);
        assertThat(organizationIdOf(tenantB)).isEqualTo(organization.getId());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .singleElement()
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .isEqualTo(SHARED_REPO);
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();
    }

    @Test
    @DisplayName("erasing a team takes it off a kept pull request that asked it for a review")
    void erase_takesAnErasedTeamOffAPullRequestOfAKeptRepository() {
        Organization organization = persistOrganization(4244L, "acme");
        bindOrganization(tenantA, organization);
        Team team = persistTeam(organization, 7103L, "reviewers");
        PullRequest asking = new PullRequest();
        asking.setNativeId(9101L);
        asking.setProvider(gitProvider);
        asking.setNumber(2);
        asking.setTitle("asks the reviewers team");
        asking.setState(Issue.State.OPEN);
        asking.setHtmlUrl("https://github.com/" + SHARED_REPO + "/pull/2");
        asking.setRepository(
                repositoryRepository.findByNameWithOwner(SHARED_REPO).orElseThrow());
        PullRequest stored = pullRequestRepository.save(asking);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        pullRequestRepository.save(stored);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(teamsFor(organization)).isEmpty();
        assertThat(pullRequestRepository.findById(stored.getId()))
                .as("tenant B still monitors the repository")
                .isPresent();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT team_id FROM pull_request_requested_team WHERE" + " pull_request_id = ?",
                        Long.class,
                        stored.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("a vendor-side GitHub uninstall runs the full purge chain, not just a status write")
    void onInstallationDeleted_runsEveryPurgeContributorNotJustAStatusWrite() {
        Organization organization = persistOrganization(4243L, "acme");
        bindOrganization(tenantA, organization);
        persistTeam(organization, 7102L, "platform");

        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C999");
        slackThread.setSlackThreadTs("1700000000.000900");
        slackThread.setCreatedAt(Instant.now());
        slackThreadRepository.save(slackThread);

        provisioningAdapter.onInstallationDeleted(5001L);

        Workspace purged = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(purged.getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);

        // Contributor evidence: Slack content (SlackWorkspacePurgeAdapter) is gone, the SCM mirror
        // (ScmWorkspacePurgeAdapter) is gone, and the Connection (ConnectionPurgeContributor) is
        // torn down rather than left ACTIVE behind a "purged" label.
        assertThat(countRows("slack_thread")).isZero();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        assertThat(connectionRepository.findByWorkspaceId(tenantA.getId()))
                .allSatisfy(connection -> assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED));

        // tenantB co-monitors the shared repo and is untouched — a vendor uninstall purges exactly
        // the one workspace that installation backs, never a sibling tenant.
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();
        assertThat(workspaceRepository.findById(tenantB.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(teamsFor(organization)).isEmpty();
    }

    @Test
    @DisplayName("a redelivered installation.deleted is a no-op on the already-purged workspace")
    void onInstallationDeleted_isIdempotentAcrossWebhookRedelivery() {
        provisioningAdapter.onInstallationDeleted(5001L);
        long repositoriesAfterFirst = repositoryRepository.count();

        provisioningAdapter.onInstallationDeleted(5001L);

        assertThat(repositoryRepository.count()).isEqualTo(repositoriesAfterFirst);
        assertThat(workspaceRepository.findById(tenantA.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
    }

    private List<Team> teamsFor(Organization organization) {
        return teamRepository.findByOrganizationIgnoreCaseAndProviderId(organization.getLogin(), gitProviderId());
    }

    private Organization persistOrganization(long nativeId, String login) {
        Organization organization = new Organization();
        organization.setNativeId(nativeId);
        organization.setLogin(login);
        organization.setName("Org " + login);
        organization.setProvider(gitProvider);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        return organizationRepository.save(organization);
    }

    private void bindOrganization(Workspace workspace, Organization organization) {
        Workspace managed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        managed.setOrganizationId(organization.getId());
        workspaceRepository.save(managed);
    }

    private User persistUser(long nativeId, String login) {
        User user = new User();
        user.setNativeId(nativeId);
        user.setProvider(gitProvider);
        user.setLogin(login);
        user.setAvatarUrl("https://github.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return userRepository.save(user);
    }

    private Team persistTeam(Organization organization, long nativeId, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProvider(gitProvider);
        team.setName(slug);
        team.setSlug(slug);
        team.setOrganization(organization.getLogin());
        team.setHtmlUrl("https://github.com/orgs/" + organization.getLogin() + "/teams/" + slug);
        team.setCreatedAt(Instant.now());
        team.setUpdatedAt(Instant.now());
        return teamRepository.save(team);
    }

    private @Nullable Long organizationIdOf(Workspace workspace) {
        return jdbcTemplate.queryForObject(
                "SELECT organization_id FROM workspace WHERE id = ?", Long.class, workspace.getId());
    }

    private long countRows(String table) {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        assertNotNull(count);
        return count;
    }

    private Repository persistRepository(long nativeId, String nameWithOwner) {
        Repository repo = new Repository();
        repo.setNativeId(nativeId);
        repo.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repo.setNameWithOwner(nameWithOwner);
        repo.setHtmlUrl("https://github.com/" + nameWithOwner);
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setDefaultBranch("main");
        repo.setPushedAt(Instant.now());
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setProvider(gitProvider);
        return repositoryRepository.save(repo);
    }

    private void persistIssue(Repository repo, int number, String title) {
        Issue issue = new Issue();
        issue.setNativeId(repo.getNativeId() * 100 + number);
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repo.getHtmlUrl() + "/issues/" + number);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setProvider(gitProvider);
        issue.setRepository(repo);
        issueRepository.save(issue);
    }

    private void persistMonitor(Workspace workspace, Repository repository) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitor.setWorkspace(workspace);
        repositoryToMonitorRepository.save(monitor);
    }

    private Long gitProviderId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }
}
