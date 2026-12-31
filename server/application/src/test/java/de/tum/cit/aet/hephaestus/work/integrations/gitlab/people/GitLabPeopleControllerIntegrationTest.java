package de.tum.cit.aet.hephaestus.work.integrations.gitlab.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository.Grant;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A connected group, which GitLab's sync also stores as a team, with one subgroup. */
@Tag("integration")
class GitLabPeopleControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final long GROUP = 810_001;
    private static final long SUBGROUP = 810_002;
    private static final long UNSEEN = 810_003;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository groupMemberships;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private TeamMembershipRepository teamMemberships;

    private Workspace workspace;
    private Organization group;
    private Team subgroup;
    private User developer;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace("groups", "Groups", "aet", AccountType.ORG, persistUser("groups-owner"));
        connectActivitySource(workspace, ensureGitLabProvider());
        group = new Organization();
        group.setNativeId(GROUP);
        group.setLogin("aet");
        group.setName("AET");
        group.setHtmlUrl("https://gitlab.com/aet");
        group.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        group = organizations.save(group);
        WorkspaceTestFixtures.linkOrganization(workspace, group.getId());
        ensureAdminMembership(workspace);
        var twin = team("aet", GROUP, null);
        subgroup = team("tools", SUBGROUP, twin.getId());
        developer = onGitLab("developer");
    }

    @Test
    @WithAdminUser
    void shouldListTheConnectedGroupOnceWithItsSubgroupInside() {
        String groups = read("/groups", TestAuthUtils.withCurrentUser());

        assertThat(keys(groups, "$[*].id")).containsExactlyInAnyOrder(groupId(), subgroupId());
        assertThat(keys(groups, "$[?(@.parentGroupId)].id")).containsExactly(subgroupId());
        assertThat(keys(groups, "$[?(@.parentGroupId)].parentGroupId")).containsExactly(groupId());
        assertThat(keys(groups, "$[*].server")).containsOnly("gitlab.com");

        var outsider = persistUser("outsider");
        ensureMembership(workspace, outsider, WorkspaceRole.MEMBER);
        long account = accountId(outsider);
        Consumer<HttpHeaders> member = headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account);
        assertThat(keys(read("/groups", member), "$[*].id")).isEmpty();
        refused("/groups/" + groupId() + "/members", member);
    }

    @Test
    @WithAdminUser
    void shouldSayWhereAMembershipComesFromAndNameOnlyAGroupThatTheReaderSees() {
        var ends = Instant.now().plus(Duration.ofDays(30));
        groupMemberships.upsertMembership(
                group.getId(),
                developer.getId(),
                OrganizationMemberRole.MEMBER,
                new Grant("DEVELOPER", "DIRECT", null, ends));
        jdbc.update(
                "INSERT INTO team_inherited_member (team_id, user_id, native_role, granted_by_group_id)"
                        + " VALUES (?, ?, 'DEVELOPER', ?)",
                subgroup.getId(),
                developer.getId(),
                GROUP);
        var guest = onGitLab("guest");
        var invited = new TeamMembership(subgroup, guest, TeamMembership.Role.MEMBER);
        invited.setNativeRole("GUEST");
        invited.setMembershipOrigin("INVITED");
        invited.setGrantedByGroupId(UNSEEN);
        teamMemberships.save(invited);
        var admin = TestAuthUtils.withCurrentUser();

        String members = read("/groups/" + subgroupId() + "/members", admin);
        String inherited = row(developer);
        assertThat(keys(members, inherited + ".origin")).containsExactly("INHERITED");
        assertThat(keys(members, inherited + ".fromGroupId")).containsExactly(groupId());
        assertThat(keys(members, inherited + ".role.name")).containsExactly("Developer");
        assertThat(keys(members, row(guest) + ".origin")).containsExactly("INVITED");
        assertThat(keys(members, row(guest) + ".fromGroupId"))
                .as("a group that the reader does not see is not named")
                .isEmpty();

        String mine = read("/memberships?person=" + key(developer) + "&person=" + key(guest), admin);
        assertThat(keys(mine, "$[?(@.personKey=='" + key(developer) + "')].groups[*].id"))
                .as("an inherited membership is only in the members of the subgroup")
                .containsExactly(groupId());
        assertThat(keys(mine, "$[?(@.personKey=='" + key(developer) + "')].groups[?(@.expiresAt)].id"))
                .containsExactly(groupId());
        assertThat(keys(mine, "$[?(@.personKey=='" + key(guest) + "')].groups[*].id"))
                .containsExactly(subgroupId());
    }

    @Test
    @WithAdminUser
    void shouldHideTheConnectedGroupAndShowItAgain() {
        var admin = TestAuthUtils.withCurrentUser();
        for (boolean hidden : List.of(true, true, false)) {
            webTestClient
                    .patch()
                    .uri(uri("/groups/" + groupId()))
                    .headers(admin)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"hidden\":" + hidden + "}")
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
            assertThat(keys(read("/groups", admin), "$[?(@.hidden==true)].id"))
                    .containsExactlyElementsOf(hidden ? List.of(groupId()) : List.of());
        }
    }

    private Team team(String name, long nativeId, @Nullable Long parent) {
        var created = new Team();
        created.setNativeId(nativeId);
        created.setName(name);
        created.setSlug(name);
        created.setOrganization(group);
        created.setParentId(parent);
        created.setHtmlUrl("https://gitlab.com/" + name);
        created.setPrivacy(Team.Privacy.VISIBLE);
        created.setProviderId(group.getProviderId());
        return teams.save(created);
    }

    private User onGitLab(String login) {
        var user = persistUser(login);
        user.setProviderId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        return userRepository.save(user);
    }

    private String read(String path, Consumer<HttpHeaders> who) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(uri(path))
                .headers(who)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void refused(String path, Consumer<HttpHeaders> who) {
        webTestClient
                .get()
                .uri(uri(path))
                .headers(who)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private String uri(String path) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/work/gitlab" + path;
    }

    private String groupId() {
        return Objects.requireNonNull(group.getId()).toString();
    }

    private String subgroupId() {
        return "subgroup-" + subgroup.getId();
    }

    private static String key(User user) {
        return "gitlab.account." + user.getId();
    }

    private static String row(User user) {
        return "$.content[?(@.person.key=='" + key(user) + "')].memberships[*]";
    }

    private static List<String> keys(String body, String path) {
        return JsonPath.read(body, path);
    }
}
