package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A connected group with one subgroup. */
@Tag("integration")
class GitLabPeopleControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final long SUBGROUP_NATIVE_ID = 57963L;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private ToolRows rows;
    private Workspace workspace;
    private long space;
    private long connection;
    private long server;
    private long group;
    private long subgroup;
    private ProviderUser developer;

    @BeforeEach
    void setUp() {
        rows = new ToolRows(fixtureRows);
        workspace = createWorkspace("groups", "Groups", "aet", AccountType.ORG, persistUser("groups-owner"));
        space = Objects.requireNonNull(workspace.getId());
        connectActivitySource(workspace, ensureGitLabProvider());
        connection = WorkspaceTestFixtures.sourceId(space);
        server = Objects.requireNonNull(ensureGitLabProvider().getId());
        group = rows.gitLabRootGroup(space, connection, server, "aet");
        subgroup = rows.gitLabGroup(space, connection, server, group, "aet/tools", SUBGROUP_NATIVE_ID);
        ensureAdminMembership(workspace);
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
        refused("/groups/" + groupId() + "/members", member, 404);
    }

    @Test
    @WithAdminUser
    void shouldSayWhereAMembershipComesFromAndNameOnlyAGroupThatTheReaderSees() {
        rows.gitLabMember(space, group, developer, "DEVELOPER", "DIRECT", null);
        OrganizationJobs.workspace(space)
                .run(() -> fixtureRows.update(
                        "UPDATE gitlab.group_member SET expires_at = now() + interval '30 days' WHERE group_id = ?",
                        group));
        rows.gitLabMember(space, subgroup, developer, "DEVELOPER", "INHERITED", group);
        var guest = onGitLab("guest");
        rows.gitLabMember(
                space,
                subgroup,
                guest,
                "GUEST",
                "INVITED",
                rows.gitLabGroup(space, connection, server, null, "unseen"));
        var unsaid = onGitLab("unsaid");
        rows.gitLabMember(space, subgroup, unsaid, "REPORTER", "UNKNOWN", null);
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
        assertThat(keys(members, row(unsaid) + ".role.name")).containsExactly("Reporter");
        assertThat(keys(members, row(unsaid) + ".origin"))
                .as("GitLab did not say it, so nobody calls it a direct membership")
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
            hide(group, hidden, 204);
            assertThat(keys(read("/groups", admin), "$[?(@.hidden==true)].id"))
                    .containsExactlyElementsOf(hidden ? List.of(groupId()) : List.of());
        }
    }

    @Test
    @WithAdminUser
    void shouldEndAMembershipAtItsDateAndWithoutAccess() {
        var blocked = onGitLab("blocked");
        rows.gitLabMember(space, subgroup, developer, "DEVELOPER", "DIRECT", null);
        rows.gitLabMember(space, subgroup, blocked, "NO_ACCESS", "DIRECT", null);
        OrganizationJobs.workspace(space)
                .run(() -> fixtureRows.update(
                        "UPDATE gitlab.group_member SET expires_at = now() - interval '1 minute' WHERE user_id = ?",
                        developer.getId()));

        assertThat(keys(
                        read("/groups/" + subgroupId() + "/members", TestAuthUtils.withCurrentUser()),
                        "$.content[*].person.key"))
                .isEmpty();
    }

    @Test
    void shouldShowAGroupForAProjectThatTheReaderCanOpenAndSayThatItsMembersAreNotVisible() {
        var reader = onGitLab("reader");
        ensureMembership(workspace, reader, WorkspaceRole.MEMBER);
        Consumer<HttpHeaders> member = signedIn(reader);
        rows.gitLabMember(space, subgroup, developer, "DEVELOPER", "DIRECT", null);
        long project = rows.gitLabProject(server, subgroup, "aet/tools/app");
        assertThat(keys(read("/groups", member), "$[*].id")).isEmpty();

        rows.connect(Tool.GITLAB, space, connection, project, reader);

        String groups = read("/groups", member);
        assertThat(keys(groups, "$[*].id")).containsExactlyInAnyOrder(groupId(), subgroupId());
        assertThat(keys(groups, "$[?(@.membersVisible==false)].id")).containsExactlyInAnyOrder(groupId(), subgroupId());
        refused("/groups/" + subgroupId() + "/members", member, 403);
    }

    @Test
    void shouldNotNameTheAuthorOfAConfidentialIssue() {
        var reader = onGitLab("reader");
        ensureMembership(workspace, reader, WorkspaceRole.MEMBER);
        var open = onGitLab("open-author");
        var confidential = onGitLab("confidential-author");
        long project = rows.gitLabProject(server, subgroup, "aet/tools/app");
        rows.connect(Tool.GITLAB, space, connection, project, reader);
        rows.gitLabIssue(project, 1, open, false);
        rows.gitLabIssue(project, 2, confidential, true);

        String people = answer("/workspaces/" + workspace.getWorkspaceSlug() + "/people", signedIn(reader));

        assertThat(keys(people, "$.content[*].key")).contains(key(open)).doesNotContain(key(confidential));
    }

    @Test
    @WithAdminUser
    void shouldNotReadAGroupThatAnotherWorkspaceConnected() {
        var other = createWorkspace("groups-b", "Other", "other", AccountType.ORG, persistUser("other-owner"));
        connectActivitySource(other, ensureGitLabProvider());
        long otherSpace = Objects.requireNonNull(other.getId());
        long foreign =
                rows.gitLabRootGroup(otherSpace, WorkspaceTestFixtures.sourceId(otherSpace), server, "elsewhere");
        rows.gitLabMember(otherSpace, foreign, developer, "OWNER", "DIRECT", null);
        var admin = TestAuthUtils.withCurrentUser();

        assertThat(keys(read("/groups", admin), "$[*].id")).containsExactlyInAnyOrder(groupId(), subgroupId());
        refused("/groups/" + foreign + "/members", admin, 404);
        hide(foreign, true, 404);
        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM gitlab.workspace_group_settings", Long.class))
                .isZero();
    }

    @Test
    @WithAdminUser
    void shouldHideWhatIsInsideAHiddenGroupFromItsMembers() {
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        rows.gitLabMember(space, subgroup, developer, "DEVELOPER", "DIRECT", null);
        Consumer<HttpHeaders> member = signedIn(developer);
        assertThat(keys(read("/groups", member), "$[*].id")).contains(subgroupId());

        hide(group, true, 204);
        assertThat(keys(read("/groups", member), "$[*].id")).isEmpty();
        refused("/groups/" + subgroupId() + "/members", member, 404);
        long account = accountId(developer);
        Consumer<HttpHeaders> instanceAdmin = headers -> headers.setBearerAuth("mock-jwt-admin-" + account);
        assertThat(keys(read("/groups", instanceAdmin), "$[*].id"))
                .as("an instance admin who is only a member here reads what a member reads")
                .isEmpty();
        refused("/groups/" + subgroupId() + "/members", instanceAdmin, 404);
        hide(workspace, instanceAdmin, group, false, 403);

        hide(group, false, 204);
        assertThat(keys(read("/groups", member), "$[*].id")).contains(subgroupId());
    }

    @Test
    void shouldHideAGroupOnlyInTheWorkspaceOfTheAdminWhenAnotherWorkspaceReadsItToo() {
        var other = createWorkspace("groups-b", "Other", "other", AccountType.ORG, persistUser("other-owner"));
        connectActivitySource(other, ensureGitLabProvider());
        long otherSpace = Objects.requireNonNull(other.getId());
        long otherGroup = rows.gitLabGroup(
                otherSpace, WorkspaceTestFixtures.sourceId(otherSpace), server, null, "aet/tools", SUBGROUP_NATIVE_ID);
        WorkspaceTestFixtures.linkGroup(other, otherGroup);
        var admin = onGitLab("first-admin");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
        var otherAdmin = onGitLab("second-admin");
        ensureMembership(other, otherAdmin, WorkspaceRole.ADMIN);
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        ensureMembership(other, developer, WorkspaceRole.MEMBER);
        rows.gitLabMember(space, subgroup, developer, "DEVELOPER", "DIRECT", null);
        rows.gitLabMember(otherSpace, otherGroup, developer, "DEVELOPER", "DIRECT", null);
        var first = signedIn(admin);
        var second = signedIn(otherAdmin);
        var member = signedIn(developer);

        hide(workspace, first, subgroup, true, 204);

        assertThat(hiddenGroups(workspace, first)).containsExactly(subgroupId());
        assertThat(keys(answer(uri(workspace, "/groups"), member), "$[*].id")).doesNotContain(subgroupId());
        assertThat(hiddenGroups(other, second)).isEmpty();
        assertThat(keys(answer(uri(other, "/groups"), member), "$[*].id")).containsExactly(Long.toString(otherGroup));

        hide(other, first, otherGroup, true, 404);
        hide(other, second, subgroup, true, 404);
        assertThat(hiddenGroups(other, second)).isEmpty();
        hide(workspace, second, subgroup, false, 404);
        hide(other, second, otherGroup, false, 204);
        assertThat(hiddenGroups(workspace, first)).containsExactly(subgroupId());
    }

    private List<String> hiddenGroups(Workspace of, Consumer<HttpHeaders> admin) {
        return keys(answer(uri(of, "/groups"), admin), "$[?(@.hidden==true)].id");
    }

    private void hide(long id, boolean hidden, int status) {
        hide(workspace, TestAuthUtils.withCurrentUser(), id, hidden, status);
    }

    private void hide(Workspace in, Consumer<HttpHeaders> who, long id, boolean hidden, int status) {
        webTestClient
                .patch()
                .uri(uri(in, "/groups/" + id))
                .headers(who)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"hidden\":" + hidden + "}")
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    /** An account from an import opens nothing until its person signs in. */
    private Consumer<HttpHeaders> signedIn(ProviderUser user) {
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        account.claim();
        long id = Objects.requireNonNull(accountRepository.saveAndFlush(account).getId());
        return headers -> headers.setBearerAuth("mock-jwt-member-" + id);
    }

    private ProviderUser onGitLab(String login) {
        var user = persistUser(login);
        user.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        return userRepository.save(user);
    }

    private String read(String path, Consumer<HttpHeaders> who) {
        return answer(uri(path), who);
    }

    private String answer(String path, Consumer<HttpHeaders> who) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(path)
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
                .uri(uri(path))
                .headers(who)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    private String uri(String path) {
        return uri(workspace, path);
    }

    private static String uri(Workspace in, String path) {
        return "/workspaces/" + in.getWorkspaceSlug() + "/work/gitlab" + path;
    }

    private String groupId() {
        return Long.toString(group);
    }

    private String subgroupId() {
        return Long.toString(subgroup);
    }

    private static String key(ProviderUser user) {
        return "gitlab.account." + user.getId();
    }

    private static String row(ProviderUser user) {
        return "$.content[?(@.person.key=='" + key(user) + "')].memberships[*]";
    }

    private static List<String> keys(String body, String path) {
        return JsonPath.read(body, path);
    }
}
