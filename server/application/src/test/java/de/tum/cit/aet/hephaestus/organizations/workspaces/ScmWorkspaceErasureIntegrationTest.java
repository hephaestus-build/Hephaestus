package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter.ScmWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitMirrorRetention;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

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
    private OrganizationJobs organizations;

    @Autowired
    private Workspaces workspaces;

    private int sweep(GitMirrorRetention retention) {
        return CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                        () -> retention.removeUnretainedMirrors(organizations, workspaces::allIds)))
                .join();
    }

    @Autowired
    private ScmItemQueryRepository itemQueries;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private ConnectedRepositoryRepository connected;

    @Autowired
    private RepositoryMonitors monitorCommands;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ScmWorkspacePurgeAdapter scmWorkspacePurgeAdapter;

    @Autowired
    private ConnectionErasures connectionErasures;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private WorkspaceRepositoryMonitorService repositoryMonitors;

    @Autowired
    private GitHubInstallationBinding installations;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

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
                "SELECT id FROM github.connected_repository WHERE workspace_id=? AND native_id=9001",
                Long.class,
                departingWorkspace);
        if (purge) purgeIdle(workspaceLifecycleService, tenantA.getWorkspaceSlug());
        else
            fixtureSql
                    .asWorkspaceCaller(repositoryMonitors)
                    .removeRepositoryMonitorsForInstallation(
                            departingWorkspace,
                            WorkspaceTestFixtures.sourceId(departingWorkspace),
                            5001L,
                            List.of(new RepositoryRemoval(9001L, SHARED_REPO)));

        if (!purge) {
            assertThat(jdbcTemplate.queryForList(
                            "SELECT refs->>'monitorId' FROM privacy_journal WHERE kind='REPOSITORY_REMOVED'"
                                    + " AND refs->>'workspaceId'=?",
                            String.class,
                            Long.toString(departingWorkspace)))
                    .containsExactly(Objects.requireNonNull(monitorId).toString());
        }

        for (Path root : roots) {
            var retention = retention(root);
            assertThat(sweep(retention)).isEqualTo(1);
            assertThat(sweep(retention)).as("a retry finds nothing left").isZero();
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
        long item = importRepository(tenantA, repositoryId);
        clearMonitors(workspaceId);
        var retention = retention(mirrorRoot);

        assertThat(sweep(retention)).isZero();
        assertThat(mirror).isDirectory();

        assertThat(WorkFixtures.withdraw(
                        workspaceId, Objects.requireNonNull(tenantA.getMembershipConnectionId()), item))
                .isTrue();
        assertThat(sweep(retention)).isEqualTo(1);
        assertThat(mirror).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("a clone that a late fetch creates after a disconnect goes with the next retention pass")
    void shouldRemoveACloneThatIsCreatedAfterTheDisconnect(boolean stopped) throws Exception {
        long repositoryId = repositoryRepository
                .findByNameWithOwner(EXCLUSIVE_REPO)
                .orElseThrow()
                .getId();
        long workspaceId = Objects.requireNonNull(tenantA.getId());
        importRepository(tenantA, repositoryId);
        if (stopped) clearMonitors(workspaceId);

        disconnect(tenantA);
        Path late = mirrorRoot.resolve(localMirror(workspaceId, repositoryId));
        Files.createDirectories(late);

        assertThat(sweep(retention(mirrorRoot))).isEqualTo(1);
        assertThat(late).doesNotExist();
    }

    private long importRepository(Workspace workspace, long repositoryId) {
        var repository = repositoryRepository.findById(repositoryId).orElseThrow();
        return WorkFixtures.supply(
                        workspace.getId(),
                        Objects.requireNonNull(workspace.getMembershipConnectionId()),
                        new ItemKind(ItemKind.GITHUB_REPOSITORY),
                        repository.getNativeId().toString(),
                        null)
                .itemId();
    }

    private void clearMonitors(long workspaceId) {
        transactions.executeWithoutResult(status -> monitorCommands.clear(workspaceId, null));
    }

    private GitMirrorRetention retention(Path root) {
        var properties = new GitRepositoryProperties(true, 1, 1024, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(root.toString());
        return new GitMirrorRetention(
                new GitRepositoryManager(
                        properties, locks, layout, GitTransportFixtures.guarded(), new SimpleMeterRegistry()),
                locks,
                layout,
                monitorCommands,
                itemQueries,
                properties,
                new SimpleMeterRegistry());
    }

    private static Path localMirror(long workspaceId, long repositoryId) {
        return Path.of("mirrors", Long.toString(workspaceId), repositoryId + ".git");
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        // The purge and the disconnect run in the workspace that they erase.
        eraser = fixtureSql.asWorkspaceCaller(eraser);
        scmWorkspacePurgeAdapter = fixtureSql.asWorkspaceCaller(scmWorkspacePurgeAdapter);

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
        assertThat(connected.findByWorkspaceId(tenantB.getId()))
                .singleElement()
                .extracting(ConnectedRepository::getNameWithOwner)
                .isEqualTo(SHARED_REPO);

        assertThat(connected.findByWorkspaceId(tenantA.getId())).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
    }

    @Test
    @DisplayName("erasing the last tenant drops the previously shared repository and its cascade")
    void erase_ofLastMonitoringTenant_dropsTheSharedRepositoryToo() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        eraser.eraseWorkspaceScmMirror(tenantB.getId());

        assertThat(repositoryRepository.count()).isZero();
        assertThat(issueRepository.count()).isZero();
        assertThat(connected.findByWorkspaceId(tenantA.getId())).isEmpty();
        assertThat(connected.findByWorkspaceId(tenantB.getId())).isEmpty();
    }

    @Test
    @DisplayName("erasure is idempotent: a second run deletes nothing and throws nothing")
    void erase_isIdempotent() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        long repositoriesAfterFirst = repositoryRepository.count();

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(repositoryRepository.count()).isEqualTo(repositoriesAfterFirst);
        assertThat(connected.findByWorkspaceId(tenantA.getId())).isEmpty();
    }

    @Test
    @DisplayName("erasure is surgical: another integration's rows and the retained sync history both" + " survive")
    void erase_leavesOtherIntegrationsAndRetainedHistoryAlone() {
        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C123");
        slackThread.setSlackThreadTs("1700000000.000100");
        long slack = WorkFixtures.active(tenantA.getId(), ThreadEvents.THREAD);
        slackThread.setConnectionId(slack);
        slackThread.setSlackTeamId("T1");
        slackThread.setItemId(WorkFixtures.supply(
                        tenantA.getId(),
                        slack,
                        ThreadEvents.THREAD,
                        SlackThreadRemoval.place("T1", slackThread.getSlackChannelId(), slackThread.getSlackThreadTs()),
                        null)
                .itemId());
        slackThread.setCreatedAt(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO slack.channel (workspace_id, connection_id, server_id, slack_team_id, slack_channel_id)
                VALUES (?, ?, ?, 'T1', ?)
                """,
                tenantA.getId(),
                slack,
                WorkFixtures.slackServer(tenantA.getId()),
                slackThread.getSlackChannelId());
        slackThreadRepository.save(slackThread);

        SyncJob syncJob = new SyncJob();
        syncJob.setWorkspaceId(tenantA.getId());
        syncJob.setConnectionId(connectionRepository
                .findByWorkspaceIdAndKind(tenantA.getId(), IntegrationKind.GITHUB)
                .getFirst()
                .getId());
        syncJob.setKind(IntegrationKind.GITHUB);
        syncJob.setType(SyncJobType.INITIAL);
        syncJob.setTrigger(SyncJobTrigger.MANUAL);
        syncJob.setStatus(SyncJobStatus.SUCCEEDED);
        syncJob.setCreatedAt(Instant.now());
        syncJobRepository.save(syncJob);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        // Slack is erased by its own eraser on its own disconnect — an SCM disconnect must not
        // reach it.
        // Counted through JDBC: slack.thread is workspace-scoped, so an unscoped JPA count() would
        // be
        // rejected by the tenancy statement inspector.
        assertThat(countRows("slack.thread")).isEqualTo(1);
        // sync_job is retained: operational audit carries no mirrored third-party content.
        assertThat(countRows("sync_job")).isEqualTo(1);
    }

    @Test
    @DisplayName("purge and GitHub disconnect erase the same rows")
    void bothTriggers_eraseTheSameRowSet() {
        // Trigger B — workspace purge via the adapter.
        assertThat(scmWorkspacePurgeAdapter.getOrder()).isEqualTo(-200);
        scmWorkspacePurgeAdapter.deleteWorkspaceData(tenantA.getId());

        assertThat(connected.findByWorkspaceId(tenantA.getId())).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();

        // Trigger A — the GitHub disconnect's local erase.
        disconnect(tenantB);

        assertThat(connected.findByWorkspaceId(tenantA.getId())).isEmpty();
        assertThat(connected.findByWorkspaceId(tenantB.getId())).isEmpty();
        assertThat(repositoryRepository.count()).isZero();
        assertThat(issueRepository.count()).isZero();
    }

    @Test
    @DisplayName("a vendor-side GitHub uninstall closes the workspace and erases nothing")
    void shouldCloseTheWorkspaceAndKeepItsDataWhenGitHubReportsTheUninstall() {
        Organization organization = persistOrganization(4243L, "acme");
        bindOrganization(tenantA, organization);
        persistTeam(organization, 7102L, "platform");

        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C999");
        slackThread.setSlackThreadTs("1700000000.000900");
        long slack = WorkFixtures.active(tenantA.getId(), ThreadEvents.THREAD);
        slackThread.setConnectionId(slack);
        slackThread.setSlackTeamId("T1");
        slackThread.setItemId(WorkFixtures.supply(
                        tenantA.getId(),
                        slack,
                        ThreadEvents.THREAD,
                        SlackThreadRemoval.place("T1", slackThread.getSlackChannelId(), slackThread.getSlackThreadTs()),
                        null)
                .itemId());
        slackThread.setCreatedAt(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO slack.channel (workspace_id, connection_id, server_id, slack_team_id, slack_channel_id)
                VALUES (?, ?, ?, 'T1', ?)
                """,
                tenantA.getId(),
                slack,
                WorkFixtures.slackServer(tenantA.getId()),
                slackThread.getSlackChannelId());
        slackThreadRepository.save(slackThread);
        long slackThreadsBefore = countRows("slack.thread");

        installations.end(
                tenantA.getId(),
                connectionRepository
                        .findByProviderAccount(tenantA.getId(), IntegrationKind.GITHUB, "5001")
                        .orElseThrow()
                        .getId(),
                5001L);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isNotNull();
        assertThat(countRows("slack.thread")).isEqualTo(slackThreadsBefore);
        assertThat(connected.findByWorkspaceId(tenantA.getId())).isNotEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isPresent();
        assertThat(teamsFor(organization)).isNotEmpty();
        assertThat(workspaceRepository.findById(tenantB.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @DisplayName("the purge after a GitHub uninstall erases a monitored repository that no item names")
    void shouldEraseWhatAnUninstalledConnectionMonitoredWhenTheWorkspaceIsPurged() {
        installations.end(
                tenantA.getId(),
                connectionRepository
                        .findByProviderAccount(tenantA.getId(), IntegrationKind.GITHUB, "5001")
                        .orElseThrow()
                        .getId(),
                5001L);
        assertThat(connectionRepository.findByWorkspaceId(tenantA.getId()))
                .singleElement()
                .satisfies(ended -> {
                    assertThat(ended.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                    assertThat(ended.getEraseAfter()).isNull();
                });
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM item WHERE workspace_id=? AND kind='github.repository' AND removed_at IS NULL",
                        Long.class,
                        tenantA.getId()))
                .isEmpty();

        purgeIdle(workspaceLifecycleService, tenantA.getWorkspaceSlug());

        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO))
                .as("tenant B still monitors it")
                .isPresent();
    }

    @Test
    @DisplayName("a redelivered installation.deleted keeps the first closing")
    void shouldKeepTheFirstClosingWhenTheUninstallIsRedelivered() {
        installations.end(
                tenantA.getId(),
                connectionRepository
                        .findByProviderAccount(tenantA.getId(), IntegrationKind.GITHUB, "5001")
                        .orElseThrow()
                        .getId(),
                5001L);
        var firstClosing =
                workspaceRepository.findById(tenantA.getId()).orElseThrow().getClosingAt();
        long repositoriesAfterFirst = repositoryRepository.count();

        installations.end(
                tenantA.getId(),
                connectionRepository
                        .findByProviderAccount(tenantA.getId(), IntegrationKind.GITHUB, "5001")
                        .orElseThrow()
                        .getId(),
                5001L);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(repositoryRepository.count()).isEqualTo(repositoriesAfterFirst);
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isEqualTo(firstClosing);
    }

    private List<Team> teamsFor(Organization organization) {
        return teamRepository.findAllByOrganizationIdAndServerId(organization.getId(), organization.getServerId());
    }

    private Organization persistOrganization(long nativeId, String login) {
        Organization organization = new Organization();
        organization.setNativeId(nativeId);
        organization.setLogin(login);
        organization.setName("Org " + login);
        organization.setServerId(Objects.requireNonNull(gitProvider.getId()));
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        return organizationRepository.save(organization);
    }

    private void bindOrganization(Workspace workspace, Organization organization) {
        Workspace managed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        workspaceRepository.save(managed);
        WorkspaceTestFixtures.linkOrganization(managed, organization.getId());
    }

    private Team persistTeam(@Nullable Organization organization, long nativeId, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setServerId(Objects.requireNonNull(gitProvider.getId()));
        team.setName(slug);
        team.setSlug(slug);
        if (organization == null) {
            team.setOrganizationMissingSince(Instant.now());
        } else {
            team.setOrganization(organization);
        }
        team.setHtmlUrl("https://github.com/orgs/acme/teams/" + slug);
        team.setCreatedAt(Instant.now());
        team.setUpdatedAt(Instant.now());
        return teamRepository.save(team);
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
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setServerId(Objects.requireNonNull(gitProvider.getId()));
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
        issue.setServerId(Objects.requireNonNull(gitProvider.getId()));
        issue.setRepository(repo);
        issueRepository.save(issue);
    }

    private void persistMonitor(Workspace workspace, Repository repository) {
        var row = new ConnectedRepository();
        row.setWorkspaceId(workspace.getId());
        row.setConnectionId(Objects.requireNonNull(workspace.getMembershipConnectionId()));
        row.setServerId(repository.getServerId());
        row.setNameWithOwner(repository.getNameWithOwner());
        row.setNativeId(repository.getNativeId());
        connected.save(row);
    }

    private Connection source(Workspace tenant) {
        return connectionRepository
                .findByIdAndWorkspaceId(Objects.requireNonNull(tenant.getMembershipConnectionId()), tenant.getId())
                .orElseThrow();
    }

    /** What the end of the workspace's connection erases, in its transaction. */
    private void disconnect(Workspace tenant) {
        Connection connection = source(tenant);
        OrganizationJobs.workspace(tenant.getId())
                .run(() ->
                        transactions.executeWithoutResult(status -> connectionErasures.erase(new WorkspaceConnectionRef(
                                connection.getKind(),
                                tenant.getId(),
                                connection.getProviderAccountId(),
                                connection.getId()))));
    }
}
