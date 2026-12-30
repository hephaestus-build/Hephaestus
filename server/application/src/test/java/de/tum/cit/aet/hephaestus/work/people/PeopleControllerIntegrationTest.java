package de.tum.cit.aet.hephaestus.work.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** One organization with a readable and a restricted repository, a team, and a secret team. */
@Tag("integration")
class PeopleControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String LOGIN = "acme";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository organizationMemberships;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private TeamMembershipRepository teamMemberships;

    @Autowired
    private PeopleService people;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    private final AtomicLong nativeIds = new AtomicLong(700_000);

    private Workspace workspace;
    private Organization organization;
    private Repository readable;
    private Repository restricted;
    private Team team;
    private Team secret;
    private User reader;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace("people", "People", LOGIN, AccountType.ORG, persistUser("people-owner"));
        connectActivitySource(workspace, ensureGitHubProvider());
        organization = new Organization();
        organization.setNativeId(nativeIds.incrementAndGet());
        organization.setLogin(LOGIN);
        organization.setHtmlUrl("https://github.com/" + LOGIN);
        organization.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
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
    void shouldLeaveOutEveryPlaceThatTheReaderMayNotOpen() {
        String mine = read("/places", as(reader));

        assertThat(keys(mine, "$[*].key")).containsExactlyInAnyOrder(root(), key(readable));
        assertThat(mine).doesNotContain("vault", "platform", "secret");
        assertThat(keys(mine, "$[?(@.key=='" + key(readable) + "')].parentKey")).containsExactly(root());

        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        assertThat(keys(read("/places", as(reader)), "$[*].key"))
                .containsExactlyInAnyOrder(root(), key(team), key(readable));

        assertThat(keys(read("/places", TestAuthUtils.withCurrentUser()), "$[*].key"))
                .contains(root(), key(team), key(secret));
    }

    @Test
    @WithAdminUser
    void shouldNarrowPlacesAndRefuseAnUnseenPlaceLikeAnUnknownOne() {
        assertThat(keys(read("/places?kind=REPOSITORY", as(reader)), "$[*].key"))
                .containsExactly(key(readable));
        assertThat(keys(read("/places?parent=" + root() + "&q=SIT", as(reader)), "$[*].key"))
                .containsExactly(key(readable));
        assertThat(keys(read("/places?tool=github", as(reader)), "$[*].tool")).containsExactly("GITHUB", "GITHUB");
        assertThat(keys(read("/places?tool=gitlab", as(reader)), "$[*].key")).isEmpty();
        assertThat(keys("[" + read("/places/" + key(readable), as(reader)) + "]", "$[*].parentKey"))
                .containsExactly(root());

        refused("/places/" + key(restricted), as(reader), 404);
        refused("/places/github.repository.0", as(reader), 404);
        refused("/places?parent=" + key(secret), as(reader), 404);
        refused("/places?followed=true", as(reader), 400);
    }

    @Test
    @WithAdminUser
    void shouldGiveEachConnectedToolWithItsOwnWords() {
        String tools = read("/tools", as(reader));

        assertThat(keys(tools, "$[?(@.connected==true)].key")).containsExactly("GITHUB");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].name")).containsExactly("GitHub");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].placeKinds[*].code")).contains("TEAM", "REPOSITORY");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].types[*].key")).contains("github.pull_request", "github.issue");
        assertThat(keys(tools, "$[?(@.key=='GITHUB')].types[?(@.key=='github.issue')].statuses[?(@.open==true)].code"))
                .containsExactly("no_reply", "open");
    }

    @Test
    @WithAdminUser
    void shouldGiveTheToolOfAPlaceAlsoToAReaderWhoCanOpenNoWork() {
        jdbc.update("DELETE FROM repository_collaborator WHERE repository_id = ?", readable.getId());
        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));

        assertThat(keys(read("/places", as(reader)), "$[*].key"))
                .contains(key(team))
                .doesNotContain(key(readable));
        assertThat(keys(read("/tools", as(reader)), "$[?(@.connected==true)].key"))
                .containsExactly("GITHUB");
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
    void shouldShowARosterOnlyToWhoeverIsInThePlaceAndToAdmins() {
        var colleague = member("colleague");
        teamMemberships.save(new TeamMembership(team, colleague, TeamMembership.Role.MAINTAINER));

        assertThat(places(read(person(colleague), as(reader)))).isEmpty();
        refused("/people?place=" + key(team), as(reader), 404);

        teamMemberships.save(new TeamMembership(team, reader, TeamMembership.Role.MEMBER));
        assertThat(places(read(person(colleague), as(reader)))).containsExactly(key(team));
        assertThat(keys(read("/people?place=" + key(team), as(reader)), "$.content[*].key"))
                .containsExactlyInAnyOrder(memberKey(colleague), memberKey(reader));

        jdbc.update(
                "UPDATE team_membership SET expires_at = now() - interval '1 day' WHERE team_id = ? AND user_id = ?",
                team.getId(),
                reader.getId());
        assertThat(places(read(person(colleague), as(reader))))
                .as("an ended membership opens nothing before the next sync removes it")
                .isEmpty();
        assertThat(places(read(person(colleague), TestAuthUtils.withCurrentUser())))
                .containsExactly(key(team));
    }

    @Test
    @WithAdminUser
    void shouldGiveTheRoleOfTheToolAndTheDateThatTheMembershipEnds() {
        organizationMemberships.upsertMembership(
                organization.getId(),
                reader.getId(),
                OrganizationMemberRole.ADMIN,
                new OrganizationMembershipRepository.Grant(
                        "ADMIN", null, null, Instant.now().plus(Duration.ofDays(30))));

        String mine = read(person(reader), as(reader));

        assertThat(keys(mine, "$.accounts[*].places[*].role")).containsExactly("ADMIN");
        assertThat(keys(mine, "$.accounts[*].places[?(@.expiresAt)].placeKey")).containsExactly(root());
        assertThat(keys(mine, "$.accounts[*].places[?(@.origin)]"))
                .as("an unknown origin is not guessed")
                .isEmpty();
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

        assertThat(people.accounts(workspace.getId(), me, "github.account." + visitor.getId()))
                .extracting(ProviderReference.Visible::id)
                .containsExactly(visitor.getId().toString());
        assertThat(people.accounts(workspace.getId(), me, "github.account." + stranger.getId()))
                .isEmpty();
        assertThat(people.accounts(workspace.getId(), me, "member.0")).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldGiveTheWorkspaceRoleOfMembersOnlyToAnAdmin() {
        var visitor = persistUser("visitor");
        openIssue(readable, visitor, 1);
        String admins = read("/people", TestAuthUtils.withCurrentUser());

        assertThat(keys(admins, role(memberKey(reader)))).containsExactly("MEMBER");
        assertThat(keys(admins, "$.content[*].workspaceRole")).contains("ADMIN");
        assertThat(keys(admins, "$.content[*].key")).contains("github.account." + visitor.getId());
        assertThat(keys(admins, role("github.account." + visitor.getId()))).isEmpty();
        assertThat(keys("[" + read(person(reader), TestAuthUtils.withCurrentUser()) + "]", "$[*].workspaceRole"))
                .containsExactly("MEMBER");

        assertThat(read("/people", as(reader))).doesNotContain("workspaceRole");
        assertThat(read(person(reader), as(reader))).doesNotContain("workspaceRole");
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
        for (String malformed : List.of("cursor=%21", "size=0", "size=101")) {
            refused("/people?" + malformed, as(reader), 400);
        }
    }

    private String read(String path, Consumer<HttpHeaders> who) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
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
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                .headers(who)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    private static List<String> keys(String body, String path) {
        return JsonPath.read(body, path);
    }

    private static String role(String person) {
        return "$.content[?(@.key=='" + person + "')].workspaceRole";
    }

    private static List<String> places(String person) {
        return keys(person, "$.accounts[*].places[*].placeKey");
    }

    private Consumer<HttpHeaders> as(User user) {
        long account = accountId(user);
        return headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account);
    }

    private String person(User user) {
        return "/people/" + memberKey(user);
    }

    private String memberKey(User user) {
        return "member." + accountId(user);
    }

    private String root() {
        return "github.root." + organization.getId();
    }

    private static String key(Team shown) {
        return "github.team." + shown.getId();
    }

    private static String key(Repository shown) {
        return "github.repository." + shown.getId();
    }

    private User member(String login) {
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
        created.setProviderId(organization.getProviderId());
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
        created.setProviderId(organization.getProviderId());
        created = repositories.save(created);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                created.getNameWithOwner(),
                created.getNativeId()));
        return created;
    }

    private void openIssue(Repository repository, User author, int number) {
        jdbc.update(
                """
                INSERT INTO issue (issue_type, native_id, provider_id, repository_id, number, state, is_locked,
                    comments_count, author_id, title)
                VALUES ('ISSUE', ?, ?, ?, ?, 'OPEN', false, 0, ?, ?)
                """,
                nativeIds.incrementAndGet(),
                repository.getProviderId(),
                repository.getId(),
                number,
                author.getId(),
                "Issue " + number);
    }
}
