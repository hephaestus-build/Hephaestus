package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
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
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubProvisioningAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService.RepositoryRemoval;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.ScmWorkspacePurgeAdapter;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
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

    private final String org = Unique.name("acme");
    private final String sharedRepo = org + "/shared";
    private final String exclusiveRepo = org + "/exclusive";
    private final long sharedNativeId = Unique.id();
    private final long installationA = Unique.id();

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
    private GitHubProvisioningAdapter provisioningAdapter;

    @Autowired
    private GitHubInstallationBinding installations;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    private IdentityProvider gitProvider;
    private Workspace tenantA;
    private Workspace tenantB;
    private long sharedId;
    private long exclusiveId;
    private long sharedIssue;
    private long exclusiveIssue;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("each role removes only the departing workspace's mirrors after repository removal or uninstall")
    void shouldRemoveOnlyTheDepartingWorkspacesMirrorsOnEveryRoleWhenItsRepositoryLeaves(boolean purge)
            throws Exception {
        long repositoryId = repositoryRepository
                .findByNameWithOwner(sharedRepo)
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
                "SELECT id FROM repository_to_monitor WHERE workspace_id=? AND native_id=?",
                Long.class,
                departingWorkspace,
                sharedNativeId);
        if (purge) workspaceLifecycleService.purgeWorkspace(tenantA.getWorkspaceSlug());
        else
            provisioningAdapter.onRepositoriesRemoved(
                    installationA, List.of(new RepositoryRemoval(sharedNativeId, sharedRepo)));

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
                .findByNameWithOwner(exclusiveRepo)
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
        var retention = retention(mirrorRoot);

        assertThat(retention.removeUnretainedMirrors()).isZero();
        assertThat(mirror).isDirectory();

        jdbcTemplate.update("UPDATE item SET removed_at=now() WHERE id=?", item);
        assertThat(retention.removeUnretainedMirrors()).isEqualTo(1);
        assertThat(mirror).doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("a clone that a late fetch creates after a disconnect goes with the next retention pass")
    void shouldRemoveACloneThatIsCreatedAfterTheDisconnect(boolean stopped) throws Exception {
        long repositoryId = repositoryRepository
                .findByNameWithOwner(exclusiveRepo)
                .orElseThrow()
                .getId();
        long workspaceId = Objects.requireNonNull(tenantA.getId());
        jdbcTemplate.update(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.repository',?,now())",
                workspaceId,
                repositoryId);
        if (stopped) repositoryToMonitorRepository.deleteAllByWorkspaceId(workspaceId);

        disconnect(tenantA);
        Path late = mirrorRoot.resolve(localMirror(workspaceId, repositoryId));
        Files.createDirectories(late);

        assertThat(retention(mirrorRoot).removeUnretainedMirrors()).isEqualTo(1);
        assertThat(late).doesNotExist();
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
        gitProvider = IdentityProviderFixtures.provider(
                gitProviderRepository, IdentityProviderType.GITHUB, "https://github.com");

        tenantA = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.installationWorkspace(installationA, org).withSlug(Unique.slug("tenant-a")),
                installationA);
        long installationB = Unique.id();
        tenantB = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaceRepository,
                connectionRepository,
                WorkspaceTestFixtures.installationWorkspace(installationB, org).withSlug(Unique.slug("tenant-b")),
                installationB);

        Repository shared = persistRepository(sharedNativeId, sharedRepo);
        Repository exclusive = persistRepository(Unique.id(), exclusiveRepo);
        sharedId = shared.getId();
        exclusiveId = exclusive.getId();
        sharedIssue = persistIssue(shared, 1, "shared issue");
        exclusiveIssue = persistIssue(exclusive, 1, "exclusive issue");

        // Both tenants monitor the shared repo; only tenant A monitors the exclusive one.
        persistMonitor(tenantA, shared);
        persistMonitor(tenantB, shared);
        persistMonitor(tenantA, exclusive);
    }

    @Test
    @DisplayName("erasing one tenant leaves a co-monitored repository and its issues fully intact")
    void erase_isCrossTenantSafe() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(repositoryRepository.findByNameWithOwner(sharedRepo)).isPresent();
        assertThat(issueTitles()).containsExactly("shared issue");
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .singleElement()
                .extracting(RepositoryToMonitor::getNameWithOwner)
                .isEqualTo(sharedRepo);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(exclusiveRepo)).isEmpty();
    }

    @Test
    @DisplayName("erasing the last tenant drops the previously shared repository and its cascade")
    void erase_ofLastMonitoringTenant_dropsTheSharedRepositoryToo() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        eraser.eraseWorkspaceScmMirror(tenantB.getId());

        assertThat(repositories()).isEmpty();
        assertThat(issueTitles()).isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .isEmpty();
    }

    @Test
    @DisplayName("erasure is idempotent: a second run deletes nothing and throws nothing")
    void erase_isIdempotent() {
        eraser.eraseWorkspaceScmMirror(tenantA.getId());
        var repositoriesAfterFirst = repositories();

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(repositories()).isEqualTo(repositoriesAfterFirst);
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
        assertThat(repositoryRepository.findByNameWithOwner(exclusiveRepo)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(sharedRepo)).isPresent();

        // Trigger A — the GitHub disconnect's local erase.
        disconnect(tenantB);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantB.getId()))
                .isEmpty();
        assertThat(repositories()).isEmpty();
        assertThat(issueTitles()).isEmpty();
    }

    @Test
    @DisplayName("GitLab disconnect erases the mirror too — its only erase trigger")
    void gitlabDisconnect_erasesTheMirror() {
        String server = "https://gitlab.example.com";
        IdentityProvider gitLab =
                IdentityProviderFixtures.provider(gitProviderRepository, IdentityProviderType.GITLAB, server);
        jdbcTemplate.update(
                "UPDATE repository SET provider_id = ? WHERE name_with_owner IN (?, ?)",
                gitLab.getId(),
                exclusiveRepo,
                sharedRepo);
        for (Workspace tenant : List.of(tenantA, tenantB)) {
            connectionRepository.deleteAll(connectionRepository.findByWorkspaceId(tenant.getId()));
        }
        WorkspaceTestFixtures.connectGitLab(connectionRepository, tenantA, server);
        WorkspaceTestFixtures.connectGitLab(connectionRepository, tenantB, server);

        disconnect(tenantA);

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(exclusiveRepo)).isEmpty();
        // Still cross-tenant safe on the GitLab path.
        assertThat(repositoryRepository.findByNameWithOwner(sharedRepo)).isPresent();
    }

    // Workspace organization ownership is unique; an organization cannot be shared by two workspaces.
    @Test
    @DisplayName("disconnect erases the org-tier mirror and releases the organization for re-binding")
    void erase_releasesTheOrganizationAndErasesItsOrgTierMirror() {
        Organization organization = persistOrganization(Unique.id(), org);
        bindOrganization(tenantA, organization);
        persistTeam(organization, Unique.id(), "backend");
        Organization other = persistOrganization(Unique.id(), Unique.name("other"));
        Team ofTheOther = persistTeam(other, Unique.id(), "backend");
        organizationMembershipRepository.upsertMembership(
                organization.getId(),
                persistUser(Unique.id(), Unique.name("acme-member")).getId(),
                OrganizationMemberRole.MEMBER);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        assertThat(teamsFor(organization)).isEmpty();
        assertThat(teamsFor(other)).extracting(Team::getId).containsExactly(ofTheOther.getId());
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
                .isEqualTo(sharedRepo);
        assertThat(repositoryRepository.findByNameWithOwner(sharedRepo)).isPresent();
    }

    /** No name leads to these teams any more, so what they hold of the organization is the only way to find them. */
    @Test
    @DisplayName("the last workspace of an organization also erases its teams that have no organization yet")
    void erase_findsTheTeamsWithoutAnOrganizationByWhatTheyHold() {
        Organization organization = persistOrganization(Unique.id(), Unique.name("acme-renamed"));
        bindOrganization(tenantA, organization);
        Long exclusive = repositoryRepository
                .findByNameWithOwner(exclusiveRepo)
                .orElseThrow()
                .getId();
        Team parent = persistTeam(organization, Unique.id(), "parent");
        Team permitted = persistTeam(null, Unique.id(), "permitted");
        Team awaited = persistTeam(null, Unique.id(), "awaited");
        for (Team team : List.of(permitted, awaited)) {
            jdbcTemplate.update(
                    "INSERT INTO team_repository_permission (team_id, repository_id, permission) VALUES (?, ?, 'READ')",
                    team.getId(),
                    exclusive);
            hideTeam(tenantA, team);
        }
        hideTeam(tenantB, awaited);
        Team requested = persistTeam(null, Unique.id(), "requested");
        requestReview(requested);
        Team child = persistTeam(null, Unique.id(), "child");
        child.setParentId(parent.getId());
        teamRepository.save(child);
        Team grandchild = persistTeam(null, Unique.id(), "grandchild");
        grandchild.setParentId(child.getId());
        teamRepository.save(grandchild);
        Team unrelated = persistTeam(null, Unique.id(), "unrelated");
        hideTeam(tenantA, unrelated);
        hideTeam(tenantB, unrelated);

        eraser.eraseWorkspaceScmMirror(tenantA.getId());

        // The team sync of the other workspace can still claim the team for which it has settings.
        assertThat(teamRepository.findAllById(
                        Stream.of(parent, permitted, awaited, requested, child, grandchild, unrelated)
                                .map(Team::getId)
                                .toList()))
                .extracting(Team::getId)
                .containsExactlyInAnyOrder(unrelated.getId(), awaited.getId());
        // A setting of a workspace that never syncs again would keep the team and its members for good.
        for (Team kept : List.of(unrelated, awaited)) {
            assertThat(teamRepository.findWorkspaceIdsWithSettings(kept.getId()))
                    .containsExactly(tenantB.getId());
        }
    }

    private void hideTeam(Workspace tenant, Team team) {
        jdbcTemplate.update(
                "INSERT INTO workspace_team_settings (workspace_id, team_id, hidden) VALUES (?, ?, true)",
                tenant.getId(),
                team.getId());
    }

    private void requestReview(Team team) {
        PullRequest asking = new PullRequest();
        asking.setNativeId(Unique.id());
        asking.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        asking.setNumber(3);
        asking.setTitle("asks a team");
        asking.setState(Issue.State.OPEN);
        asking.setHtmlUrl("https://github.com/" + exclusiveRepo + "/pull/3");
        asking.setRepository(
                repositoryRepository.findByNameWithOwner(exclusiveRepo).orElseThrow());
        PullRequest stored = pullRequestRepository.save(asking);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        pullRequestRepository.save(stored);
    }

    @Test
    @DisplayName("erasing a team takes it off a kept pull request that asked it for a review")
    void erase_takesAnErasedTeamOffAPullRequestOfAKeptRepository() {
        Organization organization = persistOrganization(Unique.id(), org);
        bindOrganization(tenantA, organization);
        Team team = persistTeam(organization, Unique.id(), "reviewers");
        PullRequest asking = new PullRequest();
        asking.setNativeId(Unique.id());
        asking.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        asking.setNumber(2);
        asking.setTitle("asks the reviewers team");
        asking.setState(Issue.State.OPEN);
        asking.setHtmlUrl("https://github.com/" + sharedRepo + "/pull/2");
        asking.setRepository(
                repositoryRepository.findByNameWithOwner(sharedRepo).orElseThrow());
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
        Organization organization = persistOrganization(Unique.id(), org);
        bindOrganization(tenantA, organization);
        persistTeam(organization, Unique.id(), "platform");

        SlackThread slackThread = new SlackThread();
        slackThread.setWorkspaceId(tenantA.getId());
        slackThread.setSlackChannelId("C999");
        slackThread.setSlackThreadTs("1700000000.000900");
        slackThread.setCreatedAt(Instant.now());
        slackThreadRepository.save(slackThread);
        long slackThreadsBefore = countRows("slack_thread");

        installations.end(installationA);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isNotNull();
        assertThat(countRows("slack_thread")).isEqualTo(slackThreadsBefore);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(tenantA.getId()))
                .isNotEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(exclusiveRepo)).isPresent();
        assertThat(teamsFor(organization)).isNotEmpty();
        assertThat(workspaceRepository.findById(tenantB.getId()).orElseThrow().getStatus())
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
    }

    @Test
    @DisplayName("the purge after a GitHub uninstall erases a monitored repository that no item names")
    void shouldEraseWhatAnUninstalledConnectionMonitoredWhenTheWorkspaceIsPurged() {
        installations.end(installationA);
        assertThat(connectionRepository.findByWorkspaceId(tenantA.getId()))
                .singleElement()
                .satisfies(ended -> {
                    assertThat(ended.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                    assertThat(ended.getEraseAfter()).isNull();
                });
        assertThat(repositoryRepository.findIndexedRepositoryIds(tenantA.getId()))
                .isEmpty();

        workspaceLifecycleService.purgeWorkspace(tenantA.getWorkspaceSlug());

        assertThat(repositoryRepository.findByNameWithOwner(exclusiveRepo)).isEmpty();
        assertThat(repositoryRepository.findByNameWithOwner(sharedRepo))
                .as("tenant B still monitors it")
                .isPresent();
    }

    @Test
    @DisplayName("a redelivered installation.deleted keeps the first closing")
    void shouldKeepTheFirstClosingWhenTheUninstallIsRedelivered() {
        installations.end(installationA);
        var firstClosing =
                workspaceRepository.findById(tenantA.getId()).orElseThrow().getClosingAt();
        var repositoriesAfterFirst = repositories();

        installations.end(installationA);

        Workspace closed = workspaceRepository.findById(tenantA.getId()).orElseThrow();
        assertThat(repositories()).isEqualTo(repositoriesAfterFirst);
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
        managed.setOrganizationId(organization.getId());
        workspaceRepository.save(managed);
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

    private @Nullable Long organizationIdOf(Workspace workspace) {
        return jdbcTemplate.queryForObject(
                "SELECT organization_id FROM workspace WHERE id = ?", Long.class, workspace.getId());
    }

    /** The rows of tenant A, whose workspace the tests erase. */
    private long countRows(String table) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE workspace_id = ?", Long.class, tenantA.getId()));
    }

    /** Which of the two repositories of this test are stored, in the order of their names. */
    private List<@Nullable String> repositories() {
        return jdbcTemplate.queryForList(
                "SELECT name_with_owner FROM repository WHERE id IN (?, ?) ORDER BY name_with_owner",
                String.class,
                sharedId,
                exclusiveId);
    }

    /** The stored issues of the two repositories. They are read by the provider id, which outlives the repository. */
    private List<@Nullable String> issueTitles() {
        return jdbcTemplate.queryForList(
                "SELECT title FROM issue WHERE native_id IN (?, ?) ORDER BY title",
                String.class,
                sharedIssue,
                exclusiveIssue);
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

    private long persistIssue(Repository repo, int number, String title) {
        Issue issue = new Issue();
        issue.setNativeId(Unique.id());
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl(repo.getHtmlUrl() + "/issues/" + number);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        issue.setRepository(repo);
        return issueRepository.save(issue).getNativeId();
    }

    private void persistMonitor(Workspace workspace, Repository repository) {
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitor.setWorkspace(workspace);
        repositoryToMonitorRepository.save(monitor);
    }

    /** What the end of the workspace's connection erases, in its transaction. */
    private void disconnect(Workspace tenant) {
        Connection connection =
                connectionRepository.findByWorkspaceId(tenant.getId()).getFirst();
        transactions.executeWithoutResult(status -> connectionErasures.erase(new WorkspaceConnectionRef(
                connection.getKind(), tenant.getId(), connection.getProviderAccountId(), connection.getId())));
    }
}
