package de.tum.cit.aet.hephaestus.context.queries.people;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** One organization with a readable and a restricted repository, a team, and a secret team. */
@Tag("integration")
class PeopleControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String LOGIN = "acme";
    private static final String TEAMS = "/work/github/teams";
    private static final String ORGANIZATIONS = "/work/github/organizations";
    private static final String REPOSITORIES = "/work/github/repositories";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository organizationMemberships;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private TeamMembershipRepository teamMemberships;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private LoginProviderRepository loginProviders;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private PeopleService people;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    private final AtomicLong nativeIds = new AtomicLong(700_000);

    private Workspace workspace;
    private Organization organization;
    private Repository readable;
    private Repository restricted;
    private Team team;
    private Team secret;
    private ProviderUser reader;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace("people", "People", LOGIN, AccountType.ORG, persistUser("people-owner"));
        connectActivitySource(workspace, ensureGitHubProvider());
        organization = new Organization();
        organization.setNativeId(nativeIds.incrementAndGet());
        organization.setLogin(LOGIN);
        organization.setHtmlUrl("https://github.com/" + LOGIN);
        organization.setServerId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        organization = organizations.save(organization);
        WorkspaceTestFixtures.linkOrganization(workspace, organization.getId());
        ensureAdminMembership(workspace);
        reader = member("reader");
        readable = repository("site");
        restricted = repository("vault");
        WorkspaceTestFixtures.everyMemberReads(jdbc, workspace.getId(), List.of(restricted.getId()));
        team = team("platform", Team.Privacy.VISIBLE);
        secret = team("secret", Team.Privacy.SECRET);
    }

    @Test
    @WithAdminUser
    void shouldLeaveOutEverythingThatTheReaderMayNotOpen() {
        String repositories = read(REPOSITORIES, as(reader));
        assertThat(ids(repositories)).containsExactly(id(readable));
        assertThat(keys(repositories, "$[*].organizationId")).containsExactly(id(organization));
        assertThat(repositories).doesNotContain("vault");
        assertThat(ids(read(ORGANIZATIONS, as(reader)))).containsExactly(id(organization));
        assertThat(ids(read(TEAMS, as(reader)))).isEmpty();

        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        String teamsOfReader = read(TEAMS, as(reader));
        assertThat(ids(teamsOfReader)).containsExactly(id(team));
        assertThat(keys(teamsOfReader, "$[*].organizationId")).containsExactly(id(organization));
        assertThat(keys(teamsOfReader, "$[*].server")).containsExactly("github.com");
        assertThat(teamsOfReader).as("only an admin is told").doesNotContain("hidden");

        assertThat(ids(read(TEAMS, TestAuthUtils.withCurrentUser())))
                .contains(id(team))
                .doesNotContain(id(secret));
        assertThat(ids(read("/work/gitlab/groups", as(reader)))).isEmpty();
        assertThat(ids(read("/work/gitlab/projects", as(reader)))).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldNameTheTeamsOfARepositoryOnlyIfTheReaderSeesThem() {
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        for (var holder : List.of(team, secret))
            jdbc.update(
                    "INSERT INTO github.team_repository (team_id, repository_id, permission) VALUES (?, ?, 'WRITE')",
                    holder.getId(),
                    readable.getId());

        assertThat(keys(read(REPOSITORIES, as(reader)), "$[*].teamIds[*]")).containsExactly(id(team));
    }

    @Test
    @WithAdminUser
    void shouldShowASecretTeamOnlyToItsMembersAndToOwnersOfTheOrganization() {
        var admin = userRepository.findAll().stream()
                .filter(user -> "admin".equals(user.getLogin()))
                .findFirst()
                .orElseThrow();
        var colleague = member("colleague");
        teamMemberships.save(new TeamMembership(secret, colleague, TeamMembership.Role.MEMBER));
        assertThat(ids(read(TEAMS, as(colleague)))).contains(id(secret));

        for (var role : List.of("MEMBER", "ADMIN")) {
            organizationMemberships.upsertMembership(
                    organization.getId(), admin.getId(), OrganizationMemberRole.valueOf(role));
            boolean owner = role.equals("ADMIN");
            var listed = ids(read(TEAMS, TestAuthUtils.withCurrentUser()));
            var colleagues = teamsOf(colleague, TestAuthUtils.withCurrentUser());
            assertThat(listed.contains(id(secret))).as(role).isEqualTo(owner);
            assertThat(colleagues.contains(id(secret))).as(role).isEqualTo(owner);
        }

        organizationMemberships.deleteByOrganizationIdAndUserIdIn(organization.getId(), List.of(admin.getId()));
        assertThat(ids(read(TEAMS, TestAuthUtils.withCurrentUser())))
                .as("who left the organization is no owner of it")
                .doesNotContain(id(secret));
    }

    @Test
    void shouldListWhoWroteStoredWorkAlsoWhenItIsClosedAndNobodyFromADeletedIssue() {
        var author = persistUser("closed-author");
        var commenter = persistUser("closed-commenter");
        var assignee = persistUser("closed-assignee");
        var deleted = persistUser("deleted-author");
        openIssue(readable, author, 1);
        openIssue(readable, deleted, 2);
        long closed = Objects.requireNonNull(jdbc.queryForObject(
                "UPDATE github.issue SET state = 'CLOSED' WHERE repository_id = ? AND number = 1 RETURNING id",
                Long.class,
                readable.getId()));
        jdbc.update(
                "UPDATE github.issue SET deleted_at = now() WHERE repository_id = ? AND number = 2", readable.getId());
        jdbc.update(
                "INSERT INTO github.comment (native_id, server_id, issue_id, author_id, body) VALUES (?, ?, ?, ?, 'Done')",
                nativeIds.incrementAndGet(),
                readable.getServerId(),
                closed,
                commenter.getId());
        jdbc.update("INSERT INTO github.issue_assignee (issue_id, user_id) VALUES (?, ?)", closed, assignee.getId());

        // An assignee stands on open work only. What somebody wrote stays theirs after the issue closed.
        assertThat(keys(read("/people", as(reader)), "$.content[*].key"))
                .contains("github.account." + author.getId(), "github.account." + commenter.getId())
                .doesNotContain("github.account." + assignee.getId(), "github.account." + deleted.getId());
    }

    @Test
    @WithAdminUser
    void shouldHideAPersonFromTheMembersUntilAnAdminShowsThemAgain() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        var admin = TestAuthUtils.withCurrentUser();
        long account = accountId(reader);
        Consumer<HttpHeaders> instanceAdmin = headers -> headers.setBearerAuth("mock-jwt-admin-" + account);

        for (String key : List.of(memberKey(member("colleague")), "github.account." + visitor.getId())) {
            String path = "/people/" + key;
            assertThat(keys(read("/people", as(reader)), "$.content[*].key")).contains(key);

            for (int repeat = 0; repeat < 2; repeat++) change(HttpMethod.PATCH, path, "{\"hidden\":true}", admin, 204);
            refused(path, as(reader), 404);
            assertThat(keys(read("/people?hidden=true", as(reader)), "$.content[*].key"))
                    .isEmpty();
            assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key"))
                    .containsExactly(key);
            assertThat(keys(read("/people", admin), "$.content[*].key")).contains(key);
            assertThat(keys(read("/people", instanceAdmin), "$.content[*].key"))
                    .as("an instance admin who enters as a member has only the member's access")
                    .doesNotContain(key);
            refused(path, instanceAdmin, 404);
            assertThat(keys(read("/people", admin), "$.content[?(@.hidden==true)].key"))
                    .containsExactly(key);
            assertThat(read(path, admin)).contains("\"hidden\":true");

            change(HttpMethod.PATCH, path, "{\"hidden\":false}", admin, 204);
            assertThat(read(path, as(reader))).doesNotContain("\"hidden\"");
            assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key"))
                    .isEmpty();
        }
    }

    @Test
    @WithAdminUser
    void shouldShowAHiddenPersonAgainThroughAnyAccountThatTheyLinked() {
        connectSlack();
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        link(visitor, IdentityProviderType.SLACK, "https://slack.com", "T-ONE");
        var admin = TestAuthUtils.withCurrentUser();
        String github = "github.account." + visitor.getId();
        change(HttpMethod.PATCH, "/people/" + github, "{\"hidden\":true}", admin, 204);

        var listed = keys(read("/people?hidden=true&member=false", admin), "$.content[*].key");
        assertThat(listed).hasSize(2).contains(github);
        String slack = listed.stream()
                .filter(key -> key.startsWith("slack."))
                .findFirst()
                .orElseThrow();
        change(HttpMethod.PATCH, "/people/" + slack, "{\"hidden\":false}", as(reader), 403);
        change(HttpMethod.PATCH, "/people/" + slack, "{\"hidden\":false}", admin, 204);

        assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key")).isEmpty();
        assertThat(keys(read("/people", as(reader)), "$.content[*].key")).contains(github);
    }

    @Test
    @WithAdminUser
    void shouldShowAgainSomebodyWhoLinkedOnlySlackAndSomebodyWhoLeft() {
        connectSlack();
        var admin = TestAuthUtils.withCurrentUser();
        long onlySlack = Objects.requireNonNull(persistAccount("Only Slack").getId());
        link(onlySlack, IdentityProviderType.SLACK, "https://slack.com", "T-ONE", "U-ONLY");
        var contributor = Membership.ofContributor(workspace, onlySlack);
        contributor.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(contributor);
        var left = member("left");
        change(HttpMethod.PATCH, person(left), "{\"hidden\":true}", admin, 204);
        change(HttpMethod.DELETE, person(left) + "/membership", null, admin, 204);

        // The list of the settings: each of its rows can show the person again.
        var slack = keys(read("/people?hidden=true&member=false", admin), "$.content[*].key").stream()
                .filter(key -> key.startsWith("slack."))
                .toList();
        assertThat(slack).hasSize(1);
        change(HttpMethod.PATCH, "/people/" + slack.getFirst(), "{\"hidden\":false}", admin, 204);
        assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key"))
                .containsExactly("github.account." + left.getId());

        change(HttpMethod.PATCH, "/people/github.account." + left.getId(), "{\"hidden\":false}", admin, 204);
        assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key")).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldMarkAnAccountAsAutomatedAndTakeOnlyThatMarkBack() {
        var script = persistUser("script");
        var bot = persistUser("bot");
        openIssue(readable, script, 1);
        openIssue(readable, bot, 2);
        jdbc.update("UPDATE provider_user SET type = 'BOT' WHERE id = ?", bot.getId());
        var admin = TestAuthUtils.withCurrentUser();
        String key = "github.account." + script.getId();
        String path = "/people/" + key + "/accounts/" + key;

        for (int repeat = 0; repeat < 2; repeat++) change(HttpMethod.PATCH, path, "{\"automated\":true}", admin, 204);
        String marked = read("/people/" + key, admin);
        assertThat(keys(marked, "$.accounts[*].automatedBy")).containsExactly("ADMIN");
        assertThat(read("/people/" + key, as(reader))).doesNotContain("automatedBy");

        change(HttpMethod.PATCH, path, "{\"automated\":false}", admin, 204);
        assertThat(keys(read("/people?automated=true", admin), "$.content[*].key"))
                .doesNotContain(key);

        String told = "github.account." + bot.getId();
        assertThat(keys(read("/people/" + told, admin), "$.accounts[*].automatedBy"))
                .containsExactly("TOOL");
        change(HttpMethod.PATCH, "/people/" + told + "/accounts/" + told, "{\"automated\":false}", admin, 409);
        change(HttpMethod.PATCH, "/people/" + key + "/accounts/" + told, "{\"automated\":true}", admin, 404);
    }

    @Test
    @WithAdminUser
    void shouldTakeAMarkAndAHideBackWhenTwoConnectionsShareOneServer() {
        ConnectionFixtures.connect(
                lifecycle,
                connections.saveAndFlush(new Connection(
                        workspace.getId(),
                        IntegrationKind.GITHUB,
                        new GitHubAppConfig(
                                workspace.getId() + 1_000_000,
                                ensureGitHubProvider().getServerUrl()))));
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        var admin = TestAuthUtils.withCurrentUser();
        String key = "github.account." + visitor.getId();
        String account = "/people/" + key + "/accounts/" + key;

        change(HttpMethod.PATCH, account, "{\"automated\":true}", admin, 204);
        assertThat(keys(read("/people/" + key, admin), "$.accounts[*].automatedBy"))
                .containsExactly("ADMIN");
        change(HttpMethod.PATCH, account, "{\"automated\":false}", admin, 204);
        assertThat(read("/people/" + key, admin)).doesNotContain("automatedBy");

        change(HttpMethod.PATCH, "/people/" + key, "{\"hidden\":true}", admin, 204);
        assertThat(keys(read("/people?hidden=true", admin), "$.content[*].key")).containsExactly(key);
        change(HttpMethod.PATCH, "/people/" + key, "{\"hidden\":false}", admin, 204);
        assertThat(keys(read("/people", as(reader)), "$.content[*].key")).contains(key);

        assertThat(keys(read("/people/me", as(reader)), "$.accounts[*].key"))
                .containsExactly("github.account." + reader.getId());
    }

    @Test
    @WithAdminUser
    void shouldRemoveAMemberAndBringThemBackWithARole() {
        var admin = TestAuthUtils.withCurrentUser();
        String membership = person(reader) + "/membership";

        for (int repeat = 0; repeat < 2; repeat++)
            change(HttpMethod.PUT, membership, "{\"role\":\"ADMIN\"}", admin, 204);
        assertThat(membership(reader)).containsEntry("role", "ADMIN").containsEntry("roleSource", "PERSON");
        change(HttpMethod.DELETE, membership + "/role", null, admin, 204);
        assertThat(membership(reader)).containsEntry("role", "ADMIN").containsEntry("roleSource", "PROVIDER");

        change(HttpMethod.DELETE, membership, null, admin, 204);
        change(HttpMethod.GET, "/people", null, as(reader), 404);
        assertThat(membership(reader)).containsKey("leftAt");
        assertThat(keys(read("/people", admin), "$.content[*].key")).doesNotContain(memberKey(reader));
        assertThat(keys(read("/people?left=true", admin), "$.content[*].key")).containsExactly(memberKey(reader));

        change(HttpMethod.PUT, membership, "{\"role\":\"MEMBER\"}", admin, 204);
        assertThat(membership(reader)).containsEntry("role", "MEMBER").doesNotContainKey("leftAt");
        assertThat(keys(read("/people", as(reader)), "$.content[*].key")).contains(memberKey(reader));
    }

    @Test
    @WithAdminUser
    void shouldRefuseEveryChangeByAMemberAndOfSomebodyWhomTheAdminDoesNotFind() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        var elsewhere = createWorkspace("elsewhere", "Elsewhere", "elsewhere", AccountType.ORG, persistUser("else"));
        var foreign = persistUser("foreign");
        ensureMembership(elsewhere, foreign, WorkspaceRole.MEMBER);
        var erased = member("erased");
        String erasedKey = memberKey(erased);
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", accountId(erased));
        var admin = TestAuthUtils.withCurrentUser();

        for (String key : List.of(memberKey(foreign), erasedKey, "member.0", "nobody")) {
            refused("/people/" + key, admin, 404);
            eachChange(key, admin, 404);
        }
        eachChange(memberKey(reader), as(reader), 403);
        // An account that no member linked has no membership to change.
        String outsider = "/people/github.account." + visitor.getId() + "/membership";
        change(HttpMethod.PUT, outsider, "{\"role\":\"MEMBER\"}", admin, 404);
        change(HttpMethod.DELETE, outsider, null, admin, 404);
        change(HttpMethod.PUT, person(reader) + "/membership", "{\"role\":\"CHIEF\"}", admin, 400);
        change(HttpMethod.PUT, person(reader) + "/membership", "{}", admin, 400);
    }

    @Test
    @WithAdminUser
    void shouldLeaveOwnersToOwnersWhoSignedInRecentlyAndKeepTheLastOne() {
        long owner = ownerOf(workspace);
        String owners = "/people/member." + owner + "/membership";
        var admin = TestAuthUtils.withCurrentUser();
        Consumer<HttpHeaders> asOwner = headers -> headers.setBearerAuth("mock-jwt-member-" + owner);

        change(HttpMethod.PUT, person(reader) + "/membership", "{\"role\":\"OWNER\"}", admin, 403);
        change(HttpMethod.PUT, owners, "{\"role\":\"MEMBER\"}", admin, 403);
        change(HttpMethod.DELETE, owners, null, admin, 403);
        change(HttpMethod.DELETE, owners + "/role", null, asOwner, 409);
        change(HttpMethod.DELETE, owners, null, asOwner, 409);
        assertThat(workspaceMembershipRepository.findStandingRole(workspace.getId(), owner))
                .contains(WorkspaceRole.OWNER);

        Consumer<HttpHeaders> longAgo = headers -> headers.setBearerAuth("mock-jwt-stale-member-" + owner);
        change(HttpMethod.PUT, person(reader) + "/membership", "{\"role\":\"OWNER\"}", longAgo, 403);
        change(HttpMethod.PUT, person(reader) + "/membership", "{\"role\":\"OWNER\"}", asOwner, 204);
        assertThat(membership(reader)).containsEntry("role", "OWNER");
    }

    @Test
    @WithAdminUser
    void shouldGiveAnInstanceAdminOutsideTheWorkspaceItsMembersWithoutTeamsOrWork() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        long instanceAdmin =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
        grantEmergencyAccess(workspace, instanceAdmin);
        var outside = new EmergencyAdmin(instanceAdmin, true);

        refused("/people", headers -> headers.setBearerAuth("mock-jwt-verified-admin-" + instanceAdmin), 404);
        String people = read("/people", outside);
        assertThat(keys(people, "$.content[*].key"))
                .contains(memberKey(reader))
                .allSatisfy(key -> assertThat(key).startsWith("member."));
        assertThat(keys(people, role(memberKey(reader)))).containsExactly("MEMBER");

        change(HttpMethod.PUT, person(reader) + "/membership", "{\"role\":\"ADMIN\"}", outside, 204);
        assertThat(membership(reader)).containsEntry("role", "ADMIN");

        for (String path : List.of(
                TEAMS,
                ORGANIZATIONS,
                REPOSITORIES,
                members(team),
                "/work/github/memberships?person=" + memberKey(reader),
                "/work/gitlab/groups",
                "/work/gitlab/projects")) refused(path, outside, 404);
    }

    @Test
    @WithAdminUser
    void shouldGiveAnInstanceAdminOutsideTheWorkspaceTheWordsOfEachToolAndNoWordOnWhatIsConnected() {
        long instanceAdmin =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
        grantEmergencyAccess(workspace, instanceAdmin);
        var outside = new EmergencyAdmin(instanceAdmin, true);
        long stranger = Objects.requireNonNull(persistAccount("Stranger").getId());
        refused("/tools", headers -> headers.setBearerAuth("mock-jwt-user-sub-" + stranger), 404);

        String tools = read("/tools", outside);
        assertThat(keys(tools, "$[*].key")).containsSubsequence("GITHUB", "GITLAB");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].placeKinds[*].code")).contains("TEAM", "REPOSITORY");
        assertThat(keys(tools, "$[*].connected")).isEmpty();
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].types[*].kind")).contains("github.pull_request");
        assertThat(keys(tools, "$[*].updatedAt")).isEmpty();
        assertThat(keys(tools, "$[*].importing")).isEmpty();
        assertThat(keys(tools, "$[*].late")).isEmpty();
        assertThat(elevations(instanceAdmin)).isOne();

        jdbc.update("UPDATE workspace SET admin_passkey_required = TRUE WHERE id = ?", workspace.getId());
        refused("/tools", new EmergencyAdmin(instanceAdmin, false), 403);

        workspace = createWorkspace("bare", "Bare", "bare", AccountType.ORG, persistUser("bare-owner"));
        grantEmergencyAccess(workspace, instanceAdmin);
        assertThat(read("/tools", outside)).isEqualTo(tools);
    }

    @Test
    @WithAdminUser
    void shouldTellAPersonAndTheAdminsWhichConnectedAccountsAreLinked() {
        connectActivitySource(workspace, ensureGitLabProvider());
        connectActivitySource(workspace, secondGitLab());
        connectSlack();
        var colleague = member("colleague");
        link(colleague, IdentityProviderType.SLACK, "https://slack.com", "T-ONE");
        signInProvider("gitlab-com", "GITLAB", "https://gitlab.com");

        String mine = read("/people/me", as(reader));
        assertThat(keys("[" + mine + "]", "$[*].key")).containsExactly(memberKey(reader));
        assertThat(links(mine))
                .containsExactly(
                        "GITHUB github.com null linked null",
                        "GITLAB gitlab.com null missing gitlab-com",
                        "GITLAB gitlab.example.org null missing null",
                        "SLACK slack.com T-ONE/Team one missing null");
        assertThat(links(read(person(reader), as(reader)))).isEqualTo(links(mine));
        assertThat(read(person(colleague), as(reader))).doesNotContain("links");

        assertThat(links(read(person(colleague), TestAuthUtils.withCurrentUser())))
                .as("an admin cannot link an account for somebody else")
                .containsExactly(
                        "GITHUB github.com null linked null",
                        "GITLAB gitlab.com null missing null",
                        "GITLAB gitlab.example.org null missing null",
                        "SLACK slack.com T-ONE/Team one linked null");

        long instanceAdmin =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
        grantEmergencyAccess(workspace, instanceAdmin);
        var outside = new EmergencyAdmin(instanceAdmin, true);
        assertThat(read(person(colleague), outside)).doesNotContain("links", "gitlab", "T-ONE");
        refused("/people/me", outside, 404);
        refused("/people?unlinked=SLACK", outside, 400);
    }

    @Test
    @WithAdminUser
    void shouldListForAdminsWhoHasNotLinkedAnAccountOnEachServerOfATool() {
        connectSlack();
        var linked = member("linked");
        var left = member("left");
        var stranger = persistUser("visitor");
        openIssue(readable, stranger, 1);
        link(linked, IdentityProviderType.SLACK, "https://slack.com", "T-ONE");
        change(HttpMethod.DELETE, person(left) + "/membership", null, TestAuthUtils.withCurrentUser(), 204);

        assertThat(keys(read("/people?unlinked=slack", TestAuthUtils.withCurrentUser()), "$.content[*].key"))
                .contains(memberKey(reader))
                .doesNotContain(memberKey(linked), memberKey(left), "github.account." + stranger.getId())
                .doesNotHaveDuplicates();
        assertThat(keys(read("/people?unlinked=GITHUB", TestAuthUtils.withCurrentUser()), "$.content[*].key"))
                .isEmpty();
        assertThat(keys(read("/people?unlinked=GITLAB", TestAuthUtils.withCurrentUser()), "$.content[*].key"))
                .as("nobody misses an account of a tool that is not connected")
                .isEmpty();

        connectActivitySource(workspace, ensureGitLabProvider());
        link(linked, IdentityProviderType.GITLAB, "https://gitlab.com", "");
        assertThat(keys(read("/people?unlinked=GITLAB", TestAuthUtils.withCurrentUser()), "$.content[*].key"))
                .contains(memberKey(reader))
                .doesNotContain(memberKey(linked));
        connectActivitySource(workspace, secondGitLab());
        assertThat(keys(read("/people?unlinked=GITLAB", TestAuthUtils.withCurrentUser()), "$.content[*].key"))
                .as("an account on one server does not stand for the other server")
                .contains(memberKey(reader), memberKey(linked));

        refused("/people?unlinked=SLACK", as(reader), 400);
        refused("/people?unlinked=jira", TestAuthUtils.withCurrentUser(), 400);
    }

    @Test
    @WithAdminUser
    void shouldGiveAHiddenMemberTheirOwnPageWithoutTellingThem() {
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        change(HttpMethod.PATCH, person(reader), "{\"hidden\":true}", TestAuthUtils.withCurrentUser(), 204);

        String mine = read("/people/me", as(reader));
        assertThat(keys("[" + mine + "]", "$[*].key")).containsExactly(memberKey(reader));
        assertThat(keys(mine, "$.accounts[*].key")).containsExactly("github.account." + reader.getId());
        assertThat(links(mine)).containsExactly("GITHUB github.com null linked null");
        assertThat(mine).doesNotContain("hidden", "membership");
        for (String self : List.of("me", memberKey(reader)))
            assertThat(keys(read("/work/github/memberships?person=" + self, as(reader)), "$[*].teams[*].id"))
                    .as(self)
                    .containsExactly(id(team));
        assertThat(keys(
                        read("/work/github/memberships?person=me", TestAuthUtils.withCurrentUser()),
                        "$[*].teams[*].id"))
                .as("me is whoever asks")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseAnUnseenTeamLikeAnUnknownOneAndAnUnknownToolAtOnce() {
        for (String unseen : List.of(id(secret), id(team), "0", "team", id(organization)))
            refused("/work/github/teams/" + unseen + "/members", as(reader), 404);
        refused("/work/github/organizations/" + id(team) + "/members", as(reader), 404);
        refused("/work/gitlab/groups/" + id(organization) + "/members", as(reader), 404);
        refused("/people?tool=jira", as(reader), 400);
        refused("/work/github/memberships?person=" + "a,".repeat(50) + "a", as(reader), 400);
    }

    @Test
    @WithAdminUser
    void shouldWidenByARepeatedFilterAndNarrowByAnotherOne() {
        assertThat(keys(read("/people?tool=gitlab&tool=github", as(reader)), "$.content[*].key"))
                .contains(memberKey(reader));
        assertThat(keys(read("/people?tool=gitlab&member=true", as(reader)), "$.content[*].key"))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldGiveEachConnectedToolWithItsOwnWords() {
        String tools = read("/tools", as(reader));

        assertThat(keys(tools, "$[?(@.connected==true)].key")).containsExactly("GITHUB");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].name")).containsExactly("GitHub");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].placeKinds[*].code")).contains("TEAM", "REPOSITORY");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].types[*].kind")).contains("github.pull_request", "github.issue");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].types[?(@.kind=='github.issue')].statuses[?(@.open==true)].code"))
                .containsExactly("no_reply", "open");
    }

    @Test
    @WithAdminUser
    void shouldGiveTheToolOfAPlaceAlsoToAReaderWhoCanOpenNoWork() {
        jdbc.update("DELETE FROM github.repository_collaborator WHERE repository_id = ?", readable.getId());
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));

        assertThat(keys(read("/tools", as(reader)), "$[?(@.connected==true)].key"))
                .containsExactly("GITHUB");
    }

    @Test
    @WithAdminUser
    void shouldTellTheLastUpdateOfAToolFromItsOwnConnectionsOnly() {
        long connection = connectionOf(workspace);
        // The fixture can have asked for a first sync. It ends here without a result.
        jdbc.update(
                "UPDATE sync_job SET status = 'CANCELLED', finished_at = now() WHERE connection_id = ?", connection);
        var elsewhere =
                createWorkspace("elsewhere", "Elsewhere", "elsewhere", AccountType.ORG, persistUser("elsewhere-owner"));
        connectActivitySource(elsewhere, ensureGitHubProvider());
        long foreign = connectionOf(elsewhere);
        jdbc.update("UPDATE sync_job SET status = 'CANCELLED', finished_at = now() WHERE connection_id = ?", foreign);
        syncJob(elsewhere, foreign, "SUCCEEDED", Instant.parse("2026-01-01T00:00:00Z"));
        syncJob(elsewhere, foreign, "RUNNING", null);

        assertThat(github("updatedAt")).isEmpty();
        assertThat(github("importing")).containsExactly(false);

        // The newest update that reached its end counts, not a later one that failed.
        syncJob(workspace, connection, "SUCCEEDED", Instant.parse("2026-02-01T00:00:00Z"));
        syncJob(workspace, connection, "SUCCEEDED", Instant.parse("2026-03-01T00:00:00Z"));
        syncJob(workspace, connection, "FAILED", Instant.parse("2026-04-01T00:00:00Z"));
        syncJob(workspace, connection, "PENDING", null);

        assertThat(github("updatedAt")).containsExactly("2026-03-01T00:00:00Z");
        assertThat(github("importing")).containsExactly(true);
        assertThat(github("late")).hasSize(1);
    }

    private List<Object> github(String field) {
        return JsonPath.read(read("/tools", as(reader)), "$[?(@.key=='GITHUB')]." + field);
    }

    private long connectionOf(Workspace target) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM connection WHERE workspace_id = ? AND kind = 'GITHUB'", Long.class, target.getId()));
    }

    private void syncJob(Workspace target, long connection, String status, @Nullable Instant finishedAt) {
        jdbc.update("""
                INSERT INTO sync_job (workspace_id, connection_id, kind, type, trigger_source, status, finished_at)
                VALUES (?, ?, 'GITHUB', 'RECONCILIATION', 'SCHEDULED', ?, ?)
                """, target.getId(), connection, status, finishedAt == null ? null : Timestamp.from(finishedAt));
    }

    @Test
    @WithAdminUser
    void shouldNameEachPersonAndNarrowPeopleByToolAndMembership() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        String outsider = "github.account." + visitor.getId();

        assertThat(keys(read("/people?member=false", as(reader)), "$.content[*].key"))
                .containsExactly(outsider);
        assertThat(keys(read("/people?member=true", as(reader)), "$.content[*].key"))
                .contains(memberKey(reader))
                .doesNotContain(outsider);
        assertThat(keys(read("/people?tool=github", as(reader)), "$.content[*].key"))
                .contains(outsider);
        assertThat(keys(read("/people?tool=gitlab", as(reader)), "$.content[*].key"))
                .isEmpty();
        assertThat(keys(read("/people?automated=true", as(reader)), "$.content[*].key"))
                .isEmpty();
        assertThat(keys(read("/people?q=VISIT", as(reader)), "$.content[*].name"))
                .hasSize(1)
                .allSatisfy(name -> assertThat(name).containsIgnoringCase("visitor"));
    }

    @Test
    @WithAdminUser
    void shouldShowWhoIsInATeamOnlyToWhoeverIsInItAndToAdmins() {
        var colleague = member("colleague");
        teamMemberships.save(new TeamMembership(team, colleague, TeamMembership.Role.MAINTAINER));
        refused(members(team), as(reader), 404);
        refused("/work/github/organizations/" + id(organization) + "/members", as(reader), 403);
        assertThat(keys(read(ORGANIZATIONS, as(reader)), "$[?(@.membersVisible==false)].id"))
                .as("it is said that the members are not visible")
                .containsExactly(id(organization));
        assertThat(teamsOf(colleague, as(reader))).isEmpty();

        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        assertThat(teamsOf(colleague, as(reader))).containsExactly(id(team));
        assertThat(keys(read(members(team), as(reader)), "$.content[*].person.key"))
                .containsExactlyInAnyOrder(memberKey(colleague), memberKey(reader));
        assertThat(keys(read(members(team) + "?q=COLL", as(reader)), "$.content[*].memberships[*].accountKey"))
                .containsExactly("github.account." + colleague.getId());
        String first = read(members(team) + "?size=1", as(reader));
        String second =
                read(members(team) + "?size=1&cursor=" + JsonPath.<String>read(first, "$.nextCursor"), as(reader));
        assertThat(keys(first, "$.content[*].person.key")).containsExactly(memberKey(colleague));
        assertThat(keys(second, "$.content[*].person.key")).containsExactly(memberKey(reader));

        teamMemberships.deleteById(new TeamMembership.Id(team.getId(), reader.getId()));
        assertThat(teamsOf(colleague, as(reader)))
                .as("who left a team no longer sees who is in it")
                .isEmpty();
        refused(members(team), as(reader), 404);
        assertThat(teamsOf(colleague, TestAuthUtils.withCurrentUser())).containsExactly(id(team));
    }

    @Test
    @WithAdminUser
    void shouldLeaveOutHiddenAndRemovedPeopleOfATeam() {
        var hidden = member("hidden");
        var removed = member("removed");
        for (var user : List.of(reader, hidden, removed))
            teamMemberships.save(new TeamMembership(team, user, TeamMembership.Role.MEMBER));
        var admin = TestAuthUtils.withCurrentUser();
        change(HttpMethod.PATCH, person(hidden), "{\"hidden\":true}", admin, 204);
        String removedKey = memberKey(removed);
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", accountId(removed));

        assertThat(keys(read(members(team), as(reader)), "$.content[*].person.key"))
                .containsExactly(memberKey(reader));
        String both = "/work/github/memberships?person=" + memberKey(hidden) + "&person=" + removedKey;
        assertThat(keys(read(both, as(reader)), "$[*].personKey")).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldLetAdminsHideATeamAndShowItAgain() {
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        var admin = TestAuthUtils.withCurrentUser();
        String path = "/work/github/teams/" + id(team);

        change(HttpMethod.PATCH, path, "{\"hidden\":true}", as(reader), 403);
        change(HttpMethod.PATCH, path, "{}", admin, 400);
        change(HttpMethod.PATCH, "/work/github/teams/" + id(secret), "{\"hidden\":true}", admin, 404);
        for (int repeat = 0; repeat < 2; repeat++) change(HttpMethod.PATCH, path, "{\"hidden\":true}", admin, 204);
        assertThat(ids(read(TEAMS, as(reader)))).isEmpty();
        refused(members(team), as(reader), 404);
        assertThat(keys(read(TEAMS, admin), "$[?(@.hidden==true)].id")).containsExactly(id(team));
        long account = accountId(reader);
        Consumer<HttpHeaders> instanceAdmin = headers -> headers.setBearerAuth("mock-jwt-admin-" + account);
        assertThat(ids(read(TEAMS, instanceAdmin)))
                .as("an instance admin who is only a member here reads what a member reads")
                .isEmpty();
        refused(members(team), instanceAdmin, 404);
        change(HttpMethod.PATCH, path, "{\"hidden\":false}", instanceAdmin, 403);

        for (int repeat = 0; repeat < 2; repeat++) change(HttpMethod.PATCH, path, "{\"hidden\":false}", admin, 204);
        assertThat(ids(read(TEAMS, as(reader)))).containsExactly(id(team));
        assertThat(keys(read(TEAMS, admin), "$[?(@.hidden==true)].id")).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldHideWhatIsInsideAHiddenTeam() {
        var inner = team("platform-ui", Team.Privacy.VISIBLE);
        inner.setParentId(team.getId());
        teams.save(inner);
        teamMemberships.save(new TeamMembership(inner, reader, TeamMembership.Role.MEMBER));
        var admin = TestAuthUtils.withCurrentUser();
        assertThat(ids(read(TEAMS, as(reader)))).contains(id(inner));

        change(HttpMethod.PATCH, "/work/github/teams/" + id(team), "{\"hidden\":true}", admin, 204);

        assertThat(ids(read(TEAMS, as(reader)))).isEmpty();
        assertThat(ids(read(TEAMS, admin))).contains(id(team), id(inner));
    }

    @Test
    @WithAdminUser
    void shouldReadMoreTeamsWithTheSameNumberOfStatements() {
        var admin = TestAuthUtils.withCurrentUser();
        List<String> paths = List.of(TEAMS, REPOSITORIES, members(team));
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        var one = paths.stream().map(path -> statements(path, admin)).toList();

        for (String name : List.of("web", "data", "infra")) {
            var more = team(name, Team.Privacy.VISIBLE);
            var person = member("in-" + name);
            teamMemberships.save(new TeamMembership(more, person, TeamMembership.Role.MEMBER));
            teamMemberships.save(new TeamMembership(team, person, TeamMembership.Role.MEMBER));
            jdbc.update(
                    "INSERT INTO github.team_repository (team_id, repository_id, permission) VALUES (?, ?, 'WRITE')",
                    more.getId(),
                    repository(name).getId());
        }

        assertThat(paths.stream().map(path -> statements(path, admin)).toList())
                .as("%s", paths)
                .isEqualTo(one);
    }

    @Test
    @WithAdminUser
    void shouldGiveTheRoleInTheWordsOfTheTool() {
        organizationMemberships.upsertMembership(organization.getId(), reader.getId(), OrganizationMemberRole.ADMIN);

        String mine = read("/work/github/memberships?person=" + memberKey(reader), as(reader));

        assertThat(keys(mine, "$[*].organizations[*].id")).containsExactly(id(organization));
        assertThat(keys(mine, "$[*].organizations[*].role.name")).containsExactly("Owner");
        assertThat(keys(mine, "$[*].accountKey")).containsExactly("github.account." + reader.getId());
        assertThat(keys(read("/work/gitlab/memberships?person=" + memberKey(reader), as(reader)), "$[*].personKey"))
                .as("no account there")
                .isEmpty();
    }

    @Test
    void shouldGiveNoRoleUntilGitHubNamesOne() {
        String path = "/work/github/memberships?person=" + memberKey(reader);
        organizationMemberships.upsertMembershipWithoutRole(organization.getId(), reader.getId());

        String unnamed = read(path, as(reader));
        assertThat(keys(unnamed, "$[*].organizations[*].id")).containsExactly(id(organization));
        assertThat(keys(unnamed, "$[*].organizations[*].role.name")).isEmpty();

        organizationMemberships.upsertMembership(organization.getId(), reader.getId(), OrganizationMemberRole.ADMIN);
        organizationMemberships.upsertMembershipWithoutRole(organization.getId(), reader.getId());
        assertThat(keys(read(path, as(reader)), "$[*].organizations[*].role.name"))
                .as("a list without roles takes no role away")
                .containsExactly("Owner");
    }

    @Test
    @WithAdminUser
    void shouldListEveryMemberAndOnlyTheOtherAccountsWhoseWorkIsVisible() {
        var nameless = persistAccount("");
        workspaceMembershipService.createMembership(
                workspace, Objects.requireNonNull(nameless.getId()), WorkspaceRole.MEMBER);
        var hidden = member("hidden");
        var membership = ensureMembership(workspace, hidden, WorkspaceRole.MEMBER);
        membership.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(membership);
        var removed = member("removed");
        var visitor = persistUser("visitor");
        var stranger = persistUser("stranger");
        openIssue(readable, visitor, 1);
        openIssue(readable, hidden, 2);
        openIssue(readable, removed, 3);
        openIssue(restricted, stranger, 4);
        String removedKey = memberKey(removed);
        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", accountId(removed));

        String people = read("/people", as(reader));

        assertThat(keys(people, "$.content[*].key"))
                .contains("member." + nameless.getId(), memberKey(reader), "github.account." + visitor.getId())
                .doesNotContain(
                        memberKey(hidden),
                        removedKey,
                        "github.account." + hidden.getId(),
                        "github.account." + removed.getId(),
                        "github.account." + stranger.getId());
        refused(person(hidden), as(reader), 404);
        refused("/people/github.account." + stranger.getId(), as(reader), 404);
    }

    @Test
    @WithAdminUser
    void shouldGiveTheAccountsBehindAKeyOnlyToAReaderWhoSeesThePerson() {
        var visitor = persistUser("visitor");
        var stranger = persistUser("stranger");
        openIssue(readable, visitor, 1);
        openIssue(restricted, stranger, 2);
        long me = accountId(reader);

        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            assertThat(people.accounts(workspace.getId(), me, "github.account." + visitor.getId()))
                    .extracting(ProviderReference.Visible::id)
                    .containsExactly(visitor.getId().toString());
            assertThat(people.accounts(workspace.getId(), me, "github.account." + stranger.getId()))
                    .isEmpty();
            assertThat(people.accounts(workspace.getId(), me, "member.0")).isEmpty();
        });
    }

    @Test
    @WithAdminUser
    void shouldGiveTheWorkspaceRoleOfMembersOnlyToAnAdmin() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        String admins = read("/people", TestAuthUtils.withCurrentUser());

        assertThat(keys(admins, role(memberKey(reader)))).containsExactly("MEMBER");
        assertThat(keys(admins, "$.content[*].membership.role")).contains("ADMIN");
        assertThat(keys(admins, "$.content[*].key")).contains("github.account." + visitor.getId());
        assertThat(keys(admins, role("github.account." + visitor.getId()))).isEmpty();
        assertThat(keys("[" + read(person(reader), TestAuthUtils.withCurrentUser()) + "]", "$[*].membership.role"))
                .containsExactly("MEMBER");

        assertThat(read("/people", as(reader))).doesNotContain("\"membership\"");
        assertThat(read(person(reader), as(reader))).doesNotContain("\"membership\"");
    }

    @Test
    @WithAdminUser
    void shouldNeitherRepeatNorSkipAPersonBetweenPages() {
        member("first");
        member("second");
        var all = keys(read("/people", as(reader)), "$.content[*].key");
        var paged = new ArrayList<String>();
        String cursor = "";
        do {
            String page = read("/people?size=2" + (cursor.isEmpty() ? "" : "&cursor=" + cursor), as(reader));
            paged.addAll(keys(page, "$.content[*].key"));
            cursor = keys(page, "$..nextCursor").stream()
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse("");
        } while (!cursor.isEmpty());

        assertThat(all).hasSizeGreaterThan(4);
        assertThat(paged).containsExactlyElementsOf(all);
        for (String malformed : List.of("cursor=%21", "size=0", "size=51")) {
            refused("/people?" + malformed, as(reader), 400);
        }
    }

    private long statements(String path, Consumer<HttpHeaders> who) {
        return requests.measure(webTestClient, client -> read(client, path, who))
                .statements();
    }

    private record EmergencyAdmin(long account, boolean verified) implements Consumer<HttpHeaders> {
        @Override
        public void accept(HttpHeaders headers) {
            headers.setBearerAuth((verified ? "mock-jwt-verified-admin-" : "mock-jwt-admin-") + account);
        }
    }

    private String address(Consumer<HttpHeaders> who) {
        return who instanceof EmergencyAdmin ? emergencyAddress(workspace) : workspace.getWorkspaceSlug();
    }

    private String read(String path, Consumer<HttpHeaders> who) {
        return read(webTestClient, path, who);
    }

    private String read(WebTestClient client, String path, Consumer<HttpHeaders> who) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/" + address(who) + path)
                .headers(who)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void refused(String path, Consumer<HttpHeaders> who, int status) {
        webTestClient
                .get()
                .uri("/workspaces/" + address(who) + path)
                .headers(who)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    private void change(HttpMethod method, String path, @Nullable String body, Consumer<HttpHeaders> who, int status) {
        var request = webTestClient
                .method(method)
                .uri("/workspaces/" + address(who) + path)
                .headers(who);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        assertThat(request.exchange()
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value())
                .as("%s %s %s", method, path, body)
                .isEqualTo(status);
    }

    private void eachChange(String key, Consumer<HttpHeaders> who, int status) {
        String path = "/people/" + key;
        change(HttpMethod.PATCH, path, "{\"hidden\":true}", who, status);
        change(HttpMethod.PATCH, path + "/accounts/github.account.1", "{\"automated\":true}", who, status);
        change(HttpMethod.PUT, path + "/membership", "{\"role\":\"ADMIN\"}", who, status);
        change(HttpMethod.DELETE, path + "/membership/role", null, who, status);
        change(HttpMethod.DELETE, path + "/membership", null, who, status);
    }

    private Map<String, Object> membership(ProviderUser user) {
        return JsonPath.read(read(person(user), TestAuthUtils.withCurrentUser()), "$.membership");
    }

    private long elevations(long account) {
        return authEvents.findByAccountSince(account, Instant.EPOCH).stream()
                .filter(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_ELEVATION)
                .count();
    }

    private static List<String> links(String person) {
        List<Map<String, Object>> links = JsonPath.read(person, "$.links[*]");
        return links.stream()
                .map(link -> link.get("tool") + " " + link.get("server") + " " + link.get("team")
                        + (link.containsKey("name") ? "/" + link.get("name") : "")
                        + (Boolean.TRUE.equals(link.get("linked")) ? " linked " : " missing ") + link.get("signIn"))
                .toList();
    }

    private void connectSlack() {
        ConnectionFixtures.connect(
                lifecycle,
                connections.saveAndFlush(
                        ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T-ONE", "Team one", null))));
    }

    private IdentityProvider secondGitLab() {
        return gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.org")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.org")));
    }

    private void link(ProviderUser user, IdentityProviderType type, String server, String team) {
        link(accountId(user), type, server, team, "U-" + user.getId());
    }

    private void link(long account, IdentityProviderType type, String server, String team, String subject) {
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(type, server)));
        var link = new Identity();
        link.setAccount(accountRepository.findById(account).orElseThrow());
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(subject);
        link.setProviderTeamId(team);
        identities.save(link);
    }

    private void signInProvider(String registrationId, String type, String server) {
        var provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.valueOf(type));
        provider.setDisplayName(registrationId);
        provider.setBaseUrl(server);
        provider.setServerId(Objects.requireNonNull(gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.valueOf(type), server)
                .orElseThrow()
                .getId()));
        provider.setClientId("test-client-id");
        provider.replaceClientSecret("test-client-secret", secrets);
        provider.setScopes("read_user");
        loginProviders.save(provider);
    }

    private static List<String> keys(String body, String path) {
        return JsonPath.read(body, path);
    }

    private static String role(String person) {
        return "$.content[?(@.key=='" + person + "')].membership.role";
    }

    private static List<String> ids(String list) {
        return keys(list, "$[*].id");
    }

    private List<String> teamsOf(ProviderUser user, Consumer<HttpHeaders> who) {
        return keys(read("/work/github/memberships?person=" + memberKey(user), who), "$[*].teams[*].id");
    }

    private static String members(Team shown) {
        return "/work/github/teams/" + id(shown) + "/members";
    }

    private Consumer<HttpHeaders> as(ProviderUser user) {
        long account = accountId(user);
        return headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account);
    }

    private String person(ProviderUser user) {
        return "/people/" + memberKey(user);
    }

    private String memberKey(ProviderUser user) {
        return "member." + accountId(user);
    }

    private static String id(Organization shown) {
        return Objects.requireNonNull(shown.getId()).toString();
    }

    private static String id(Team shown) {
        return Objects.requireNonNull(shown.getId()).toString();
    }

    private static String id(Repository shown) {
        return Objects.requireNonNull(shown.getId()).toString();
    }

    private ProviderUser member(String login) {
        var user = persistUser(login);
        ensureMembership(workspace, user, WorkspaceRole.MEMBER);
        return user;
    }

    private Team team(String name, Team.Privacy privacy) {
        var created = new Team();
        created.setNativeId(nativeIds.incrementAndGet());
        created.setName(name);
        created.setSlug(name);
        created.setOrganization(organization);
        created.setHtmlUrl("https://github.com/orgs/" + LOGIN + "/teams/" + name);
        created.setPrivacy(privacy);
        created.setServerId(organization.getServerId());
        return teams.save(created);
    }

    private Repository repository(String name) {
        var created = new Repository();
        created.setNativeId(nativeIds.incrementAndGet());
        created.setName(name);
        created.setNameWithOwner(LOGIN + "/" + name);
        created.setHtmlUrl("https://github.com/" + LOGIN + "/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setPrivate(true);
        created.setServerId(organization.getServerId());
        created = repositories.save(created);
        monitors.save(connectedRepository(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                created.getNameWithOwner(),
                created.getNativeId()));
        return created;
    }

    private void openIssue(Repository repository, ProviderUser author, int number) {
        jdbc.update(
                """
                INSERT INTO github.issue (native_id, server_id, repository_id, number, state, is_locked,
                    comments_count, author_id, title)
                VALUES (?, ?, ?, ?, 'OPEN', false, 0, ?, ?)
                """,
                nativeIds.incrementAndGet(),
                repository.getServerId(),
                repository.getId(),
                number,
                author.getId(),
                "Issue " + number);
    }
}
