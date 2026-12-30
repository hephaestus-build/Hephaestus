package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitMirrorRetention;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.ScmWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
    private ItemIndexService items;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private RepositoryMonitorCommands monitorCommands;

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
    private ConnectionErasures connectionErasures;

    @Autowired
    private TransactionTemplate transactions;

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
                "SELECT id FROM repository_to_monitor WHERE workspace_id=? AND native_id=9001",
                Long.class,
                departingWorkspace);
        if (purge) workspaceLifecycleService.purgeWorkspace(tenantA.getWorkspaceSlug());
        else
            repositoryMonitors.removeRepositoryMonitorsForInstallation(
                    5001L, List.of(new RepositoryRemoval(9001L, SHARED_REPO)));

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
        long item = importRepository(tenantA, repositoryId);
        clearMonitors(workspaceId);
        var retention = retention(mirrorRoot);

        assertThat(retention.removeUnretainedMirrors()).isZero();
        assertThat(mirror).isDirectory();

        jdbcTemplate.queryForList("SELECT item_end(?,?,now())", workspaceId, item);
        assertThat(retention.removeUnretainedMirrors()).isEqualTo(1);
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

        assertThat(retention(mirrorRoot).removeUnretainedMirrors()).isEqualTo(1);
        assertThat(late).doesNotExist();
    }

    private long importRepository(Workspace workspace, long repositoryId) {
        return items.importRoot(
                        new ItemRegistration(workspace.getId(), ScmItemEvents.REPOSITORY, repositoryId, null, null),
                        Objects.requireNonNull(workspace.getMembershipConnectionId()))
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
                repositoryRepository,
                properties,
                new SimpleMeterRegistry());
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
        syncJob.setWorkspaceId(tenantA.getId());
        syncJob.setConnectionId(connectionRepository
                .findByWorkspaceId(tenantA.getId())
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
        disconnect(tenantB);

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
        String server = "https://gitlab.example.com";
        IdentityProvider gitLab = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, server)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(IdentityProviderType.GITLAB, server)));
        jdbcTemplate.update(
                "UPDATE repository SET provider_id = ? WHERE name_with_owner IN (?, ?)",
                gitLab.getId(),
                EXCLUSIVE_REPO,
                SHARED_REPO);
        for (var tenant : List.of(tenantA, tenantB)) {
            clearMonitors(tenant.getId());
            var previous = source(tenant);
            ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
            connectionRepository.saveAndFlush(previous);
            WorkspaceTestFixtures.connectGitLab(connectionRepository, tenant, server);
            persistMonitor(
                    tenant,
                    repositoryRepository.findByNameWithOwner(SHARED_REPO).orElseThrow());
        }
        persistMonitor(
                tenantA,
                repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO).orElseThrow());

        disconnect(tenantA);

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
        Organization other = persistOrganization(4243L, "other");
        Team ofTheOther = persistTeam(other, 7102L, "backend");
        organizationMembershipRepository.upsertMembership(
                organization.getId(), persistUser(8101L, "acme-member").getId(), OrganizationMemberRole.MEMBER);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(teamsFor(organization)).isEmpty();
        assertThat(teamsFor(other)).extracting(Team::getId).containsExactly(ofTheOther.getId());
        assertThat(organizationMembershipRepository.findByOrganizationId(organization.getId()))
                .isEmpty();

        assertThat(WorkspaceTestFixtures.organizationOf(tenantA)).isNull();

        // The Organization identity row itself is global and survives — never deleted.
        assertThat(organizationRepository.findById(organization.getId())).isPresent();

        bindOrganization(tenantB, organization);
        assertThat(WorkspaceTestFixtures.organizationOf(tenantB)).isEqualTo(organization.getId());

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .singleElement()
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .isEqualTo(SHARED_REPO);
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO)).isPresent();
    }

    /** No name leads to these teams any more, so what they hold of the organization is the only way to find them. */
    @Test
    @DisplayName("the last workspace of an organization also erases its teams that have no organization yet")
    void erase_findsTheTeamsWithoutAnOrganizationByWhatTheyHold() {
        Organization organization = persistOrganization(4245L, "acme-renamed");
        bindOrganization(tenantA, organization);
        Long exclusive = repositoryRepository
                .findByNameWithOwner(EXCLUSIVE_REPO)
                .orElseThrow()
                .getId();
        Team parent = persistTeam(organization, 7201L, "parent");
        Team permitted = persistTeam(null, 7202L, "permitted");
        Team awaited = persistTeam(null, 7207L, "awaited");
        for (Team team : List.of(permitted, awaited)) {
            jdbcTemplate.update(
                    "INSERT INTO team_repository_permission (team_id, repository_id, permission) VALUES (?, ?, 'READ')",
                    team.getId(),
                    exclusive);
            hideTeam(tenantA, team);
        }
        hideTeam(tenantB, awaited);
        Team requested = persistTeam(null, 7203L, "requested");
        requestReview(requested);
        Team child = persistTeam(null, 7204L, "child");
        child.setParentId(parent.getId());
        teamRepository.save(child);
        Team grandchild = persistTeam(null, 7205L, "grandchild");
        grandchild.setParentId(child.getId());
        teamRepository.save(grandchild);
        Team unrelated = persistTeam(null, 7206L, "unrelated");
        hideTeam(tenantA, unrelated);
        hideTeam(tenantB, unrelated);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        // The team sync of the other workspace can still claim the team for which it has settings.
        assertThat(teamRepository.findAllByNativeIdInAndProviderId(
                        List.of(7201L, 7202L, 7203L, 7204L, 7205L, 7206L, 7207L),
                        Objects.requireNonNull(gitProvider.getId())))
                .extracting(Team::getId)
                .containsExactlyInAnyOrder(unrelated.getId(), awaited.getId());
        // A setting of a workspace that never syncs again would keep the team and its members for good.
        for (Team kept : List.of(unrelated, awaited)) {
            assertThat(teamRepository.findWorkspaceIdsWithSettings(kept.getId()))
                    .containsExactly(tenantB.getId());
        }
    }

    @Test
    void shouldKeepTheTeamAndSettingsWhenAnotherConnectionMonitorsItsRepository() {
        bindOrganization(tenantA, persistOrganization(4246L, "acme"));
        var peer = new Connection(tenantA.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(5003L, null));
        ConnectionFixtures.reachState(peer, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(peer);
        repositoryToMonitorRepository.save(
                WorkspaceTestFixtures.repositoryMonitor(tenantA, peer.getId(), SHARED_REPO, 9001L));
        var shared = persistTeam(null, 7301L, "shared");
        var exclusive = persistTeam(null, 7302L, "exclusive");
        for (var entry : Map.of(SHARED_REPO, shared, EXCLUSIVE_REPO, exclusive).entrySet()) {
            var team = entry.getValue();
            jdbcTemplate.update(
                    "INSERT INTO team_repository_permission (team_id, repository_id, permission) VALUES (?, ?, 'READ')",
                    team.getId(),
                    repositoryRepository
                            .findByNameWithOwner(entry.getKey())
                            .orElseThrow()
                            .getId());
            hideTeam(tenantA, team);
        }

        disconnect(tenantA);

        assertThat(teamRepository.findById(exclusive.getId())).isEmpty();
        assertThat(teamRepository.findById(shared.getId())).isPresent();
        assertThat(teamRepository.findWorkspaceIdsWithSettings(shared.getId())).containsExactly(tenantA.getId());
    }

    private void hideTeam(Workspace tenant, Team team) {
        jdbcTemplate.update(
                "INSERT INTO workspace_team_settings (workspace_id, team_id, hidden) VALUES (?, ?, true)",
                tenant.getId(),
                team.getId());
    }

    private void requestReview(Team team) {
        PullRequest asking = new PullRequest();
        asking.setNativeId(9102L);
        asking.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        asking.setNumber(3);
        asking.setTitle("asks a team");
        asking.setState(Issue.State.OPEN);
        asking.setHtmlUrl("https://github.com/" + EXCLUSIVE_REPO + "/pull/3");
        asking.setRepository(
                repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO).orElseThrow());
        PullRequest stored = pullRequestRepository.save(asking);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        pullRequestRepository.save(stored);
    }

    @Test
    @DisplayName("erasing a team takes it off a kept pull request that asked it for a review")
    void erase_takesAnErasedTeamOffAPullRequestOfAKeptRepository() {
        Organization organization = persistOrganization(4244L, "acme");
        bindOrganization(tenantA, organization);
        Team team = persistTeam(organization, 7103L, "reviewers");
        PullRequest asking = new PullRequest();
        asking.setNativeId(9101L);
        asking.setProviderId(Objects.requireNonNull(gitProvider.getId()));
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
    @DisplayName("a vendor-side GitHub uninstall closes the workspace and erases nothing")
    void shouldCloseTheWorkspaceAndKeepItsDataWhenGitHubReportsTheUninstall() {
        Organization organization = persistOrganization(4243L, "acme");
        bindOrganization(tenantA, organization);
        persistTeam(organization, 7102L, "platform");

        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C999");
        slackThread.setSlackThreadTs("1700000000.000900");
        slackThread.setCreatedAt(Instant.now());
        slackThreadRepository.save(slackThread);
        long slackThreadsBefore = countRows("slack_thread");

        installations.end(5001L);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isNotNull();
        assertThat(countRows("slack_thread")).isEqualTo(slackThreadsBefore);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isNotEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isPresent();
        assertThat(teamsFor(organization)).isNotEmpty();
        assertThat(workspaceRepository.findById(tenantB.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @DisplayName("the purge after a GitHub uninstall erases a monitored repository that no item names")
    void shouldEraseWhatAnUninstalledConnectionMonitoredWhenTheWorkspaceIsPurged() {
        installations.end(5001L);
        assertThat(connectionRepository.findByWorkspaceId(tenantA.getId()))
                .singleElement()
                .satisfies(ended -> {
                    assertThat(ended.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                    assertThat(ended.getEraseAfter()).isNull();
                });
        assertThat(repositoryRepository.findIndexedRepositoryIds(tenantA.getId()))
                .isEmpty();

        workspaceLifecycleService.purgeWorkspace(tenantA.getWorkspaceSlug());

        assertThat(repositoryRepository.findByNameWithOwner(EXCLUSIVE_REPO)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(SHARED_REPO))
                .as("tenant B still monitors it")
                .isPresent();
    }

    @Test
    @DisplayName("a redelivered installation.deleted keeps the first closing")
    void shouldKeepTheFirstClosingWhenTheUninstallIsRedelivered() {
        installations.end(5001L);
        var firstClosing =
                workspaceRepository.findById(tenantA.getId()).orElseThrow().getClosingAt();
        long repositoriesAfterFirst = repositoryRepository.count();

        installations.end(5001L);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(repositoryRepository.count()).isEqualTo(repositoriesAfterFirst);
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isEqualTo(firstClosing);
    }

    private List<Team> teamsFor(Organization organization) {
        return teamRepository.findAllByOrganizationIdAndProviderId(organization.getId(), organization.getProviderId());
    }

    private Organization persistOrganization(long nativeId, String login) {
        Organization organization = new Organization();
        organization.setNativeId(nativeId);
        organization.setLogin(login);
        organization.setName("Org " + login);
        organization.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        return organizationRepository.save(organization);
    }

    private void bindOrganization(Workspace workspace, Organization organization) {
        Workspace managed = workspaceRepository.findById(workspace.getId()).orElseThrow();
        workspaceRepository.save(managed);
        WorkspaceTestFixtures.linkOrganization(managed, organization.getId());
    }

    private User persistUser(long nativeId, String login) {
        User user = new User();
        user.setNativeId(nativeId);
        user.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        user.setLogin(login);
        user.setAvatarUrl("https://github.com/" + login + ".png");
        user.setHtmlUrl("https://github.com/" + login);
        user.setType(User.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        return userRepository.save(user);
    }

    private Team persistTeam(@Nullable Organization organization, long nativeId, String slug) {
        Team team = new Team();
        team.setNativeId(nativeId);
        team.setProviderId(Objects.requireNonNull(gitProvider.getId()));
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
        repo.setPushedAt(Instant.now());
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setProviderId(Objects.requireNonNull(gitProvider.getId()));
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
        issue.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        issue.setRepository(repo);
        issueRepository.save(issue);
    }

    private void persistMonitor(Workspace workspace, Repository repository) {
        repositoryToMonitorRepository.save(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
    }

    private Connection source(Workspace tenant) {
        return connectionRepository
                .findByIdAndWorkspaceId(Objects.requireNonNull(tenant.getMembershipConnectionId()), tenant.getId())
                .orElseThrow();
    }

    /** What the end of the workspace's connection erases, in its transaction. */
    private void disconnect(Workspace tenant) {
        Connection connection = source(tenant);
        transactions.executeWithoutResult(status -> connectionErasures.erase(new WorkspaceConnectionRef(
                connection.getKind(), tenant.getId(), connection.getProviderAccountId(), connection.getId())));
    }
}
