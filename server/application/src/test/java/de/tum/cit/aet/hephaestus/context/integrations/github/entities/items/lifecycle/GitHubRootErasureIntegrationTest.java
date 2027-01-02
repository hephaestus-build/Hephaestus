package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** What a purge and a disconnect take of an organization, its teams and its members, and what they leave. */
class GitHubRootErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ScmWorkspaceContentEraser eraser;

    @Autowired
    private ConnectionErasures disconnects;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository members;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectedRepositoryRepository connected;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private ProviderUserRepository users;

    /** The owner of the tables, because row security hides what a workspace set. */
    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();

    private IdentityProvider provider;
    private Workspace departing;
    private Workspace staying;
    private Repository shared;
    private Repository exclusive;
    private Organization organization;

    @BeforeEach
    void twoWorkspacesReadOneRepository() {
        databaseTestUtils.cleanDatabase();
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        departing = workspace(5001L, "departing");
        staying = workspace(5002L, "staying");
        shared = repository(9001L, "acme/shared");
        exclusive = repository(9002L, "acme/exclusive");
        connect(departing, sourceOf(departing), shared);
        connect(departing, sourceOf(departing), exclusive);
        connect(staying, sourceOf(staying), shared);
        organization = organization(4242L, "acme");
        hold(departing, organization);
    }

    @Test
    void shouldKeepTheRosterUntilItsLastWorkspaceReleasesIt() {
        hold(staying, organization);
        Team team = team(organization, 7101L, "backend");
        long person = users.saveAndFlush(TestUserFactory.createUser(8101L, "member", provider))
                .getId();
        members.upsertMembership(organization.getId(), person, OrganizationMemberRole.MEMBER);
        hide(departing, team);
        hide(staying, team);

        purge(departing);

        assertThat(workspacesThatSet(team)).containsExactly(staying.getId());
        assertThat(teams.findById(team.getId())).isPresent();
        assertThat(members.findUserIdsByOrganizationId(organization.getId())).containsExactly(person);

        purge(staying);

        assertThat(teams.findById(team.getId())).isEmpty();
        assertThat(members.findUserIdsByOrganizationId(organization.getId())).isEmpty();
    }

    @Test
    void shouldDeleteTheTeamsAndTheMembersOfTheReleasedOrganizationOnly() {
        Team own = team(organization, 7101L, "backend");
        Organization another = organization(4243L, "another");
        hold(staying, another);
        Team kept = team(another, 7102L, "backend");
        long person = users.saveAndFlush(TestUserFactory.createUser(8101L, "member", provider))
                .getId();
        for (Organization of : List.of(organization, another))
            members.upsertMembership(of.getId(), person, OrganizationMemberRole.MEMBER);
        hide(departing, own);
        hide(staying, kept);

        purge(departing);

        assertThat(teams.findById(own.getId())).isEmpty();
        assertThat(teams.findById(kept.getId())).isPresent();
        assertThat(members.findUserIdsByOrganizationId(organization.getId())).isEmpty();
        assertThat(members.findUserIdsByOrganizationId(another.getId())).containsExactly(person);
        assertThat(workspacesThatSet(kept)).containsExactly(staying.getId());
        assertThat(organizations.findById(organization.getId()))
                .as("the organization has no workspace and can get one again")
                .isPresent();
        hold(workspace(5003L, "returning"), organization);
    }

    /** A purge leaves nothing that the workspace set, also for a team that the workspace never reached. */
    @Test
    void shouldDeleteEverySettingOfAPurgedWorkspace() {
        Organization another = organization(4243L, "another");
        Team foreign = team(another, 7102L, "foreign");
        hide(departing, foreign);
        hide(staying, foreign);

        purge(departing);

        assertThat(workspacesThatSet(foreign)).containsExactly(staying.getId());
    }

    /** Nothing names the workspace of these teams, so what they hold of the organization is the only way to them. */
    @Test
    void shouldFindTheTeamsWithoutAnOrganizationByWhatTheyHold() {
        Team parent = team(organization, 7201L, "parent");
        Team permitted = team(null, 7202L, "permitted");
        Team awaited = team(null, 7207L, "awaited");
        for (Team team : List.of(permitted, awaited)) {
            permit(team, exclusive);
            hide(departing, team);
        }
        hide(staying, awaited);
        Team requested = team(null, 7203L, "requested");
        askForAReview(requested, exclusive);
        Team child = team(null, 7204L, "child");
        child.setParentId(parent.getId());
        teams.saveAndFlush(child);
        Team grandchild = team(null, 7205L, "grandchild");
        grandchild.setParentId(child.getId());
        teams.saveAndFlush(grandchild);
        Team unrelated = team(null, 7206L, "unrelated");
        hide(departing, unrelated);
        hide(staying, unrelated);

        purge(departing);

        // The team sync of the other workspace can still claim the team for which it has settings.
        assertThat(jdbc.queryForList("SELECT id FROM github.team", Long.class))
                .containsExactlyInAnyOrder(unrelated.getId(), awaited.getId());
        // A setting of a workspace that never syncs again would keep the team and its members for good.
        for (Team kept : List.of(unrelated, awaited))
            assertThat(workspacesThatSet(kept)).containsExactly(staying.getId());
    }

    @Test
    void shouldKeepATeamWithItsSettingsWhileAnotherConnectionReadsItsRepository() {
        var peer = new Connection(departing.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(5003L, null));
        ConnectionFixtures.reachState(peer, ConnectionState.ACTIVE);
        connect(departing, connections.saveAndFlush(peer).getId(), shared);
        Team ofShared = team(null, 7301L, "of-shared");
        Team ofExclusive = team(null, 7302L, "of-exclusive");
        permit(ofShared, shared);
        permit(ofExclusive, exclusive);
        hide(departing, ofShared);
        hide(departing, ofExclusive);

        var ended = connections
                .findByIdAndWorkspaceId(WorkspaceTestFixtures.connectionOf(departing), departing.getId())
                .orElseThrow();
        OrganizationJobs.workspace(departing.getId())
                .run(() -> transactions.executeWithoutResult(status -> disconnects.erase(new WorkspaceConnectionRef(
                        ended.getKind(), departing.getId(), ended.getProviderAccountId(), ended.getId()))));

        assertThat(teams.findById(ofExclusive.getId())).isEmpty();
        assertThat(teams.findById(ofShared.getId())).isPresent();
        assertThat(workspacesThatSet(ofShared)).containsExactly(departing.getId());
    }

    @Test
    void shouldTakeADeletedTeamOffAPullRequestThatAnotherWorkspaceReads() {
        Team reviewers = team(organization, 7103L, "reviewers");
        long asking = askForAReview(reviewers, shared);

        purge(departing);

        assertThat(teams.findById(reviewers.getId())).isEmpty();
        assertThat(pullRequests.findById(asking)).isPresent();
        assertThat(jdbc.queryForList(
                        "SELECT team_id FROM github.requested_team WHERE pull_request_id = ?", Long.class, asking))
                .isEmpty();
    }

    private void purge(Workspace workspace) {
        OrganizationJobs.workspace(workspace.getId()).run(() -> eraser.eraseWorkspaceScmMirror(workspace.getId()));
    }

    private Workspace workspace(long installation, String slug) {
        return WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, "acme")
                        .withSlug(slug),
                installation);
    }

    private static long sourceOf(Workspace workspace) {
        return WorkspaceTestFixtures.sourceId(workspace.getId());
    }

    private Repository repository(long nativeId, String path) {
        var row = new Repository();
        row.setNativeId(nativeId);
        row.setServerId(serverId());
        row.setName(path.substring(path.indexOf('/') + 1));
        row.setNameWithOwner(path);
        row.setHtmlUrl("https://github.com/" + path);
        row.setDefaultBranch("main");
        row.setVisibility(Repository.Visibility.PRIVATE);
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        return repositories.saveAndFlush(row);
    }

    private void connect(Workspace workspace, long connectionId, Repository repository) {
        var row = new ConnectedRepository();
        row.setWorkspaceId(workspace.getId());
        row.setConnectionId(connectionId);
        row.setServerId(serverId());
        row.setNameWithOwner(repository.getNameWithOwner());
        row.setNativeId(repository.getNativeId());
        connected.saveAndFlush(row);
    }

    private Organization organization(long nativeId, String login) {
        organizations.upsert(nativeId, serverId(), login, login, null, "https://github.com/" + login);
        return organizations.findByNativeIdAndServerId(nativeId, serverId()).orElseThrow();
    }

    private void hold(Workspace workspace, Organization held) {
        jdbc.update(
                "INSERT INTO github.workspace_organization (workspace_id, connection_id, organization_id) VALUES (?,?,?)",
                workspace.getId(),
                sourceOf(workspace),
                held.getId());
    }

    private Team team(@Nullable Organization of, long nativeId, String slug) {
        var row = new Team();
        row.setNativeId(nativeId);
        row.setServerId(serverId());
        row.setName(slug);
        row.setSlug(slug);
        if (of == null) row.setOrganizationMissingSince(Instant.now());
        else row.setOrganization(of);
        row.setHtmlUrl("https://github.com/orgs/acme/teams/" + slug);
        row.setCreatedAt(Instant.now());
        row.setUpdatedAt(Instant.now());
        return teams.saveAndFlush(row);
    }

    private void permit(Team team, Repository repository) {
        jdbc.update(
                "INSERT INTO github.team_repository (team_id, repository_id, permission) VALUES (?, ?, 'READ')",
                team.getId(),
                repository.getId());
    }

    private void hide(Workspace workspace, Team team) {
        jdbc.update(
                "INSERT INTO github.workspace_team (workspace_id, team_id, hidden) VALUES (?, ?, true)",
                workspace.getId(),
                team.getId());
    }

    private List<Long> workspacesThatSet(Team team) {
        return jdbc.query(
                "SELECT workspace_id FROM github.workspace_team WHERE team_id = ? ORDER BY workspace_id",
                (row, _) -> row.getLong(1),
                team.getId());
    }

    private long askForAReview(Team team, Repository repository) {
        var pull = new PullRequest();
        pull.setNativeId(9100L);
        pull.setServerId(serverId());
        pull.setNumber(3);
        pull.setTitle("asks a team");
        pull.setState(GitHubWork.State.OPEN);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/3");
        pull.setRepository(repository);
        var stored = pullRequests.saveAndFlush(pull);
        stored.replaceRequestedTeams(Set.of(team), Instant.now());
        return pullRequests.saveAndFlush(stored).getId();
    }

    private long serverId() {
        return Objects.requireNonNull(provider.getId());
    }
}
