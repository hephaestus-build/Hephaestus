package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Activity offers and takes the teams that People shows to this reader, and no other. */
@Tag("integration")
class ActivityTeamsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    private ToolRows rows;
    private Workspace workspace;
    private long space;
    private long organization;
    private long platform;
    private long web;
    private User insider;

    @BeforeEach
    void setUp() {
        rows = new ToolRows(jdbc);
        workspace = createWorkspace("teams", "Teams", "teams-now", AccountType.ORG, persistUser("teams-owner"));
        space = Objects.requireNonNull(workspace.getId());
        var provider = ensureGitHubProvider();
        long server = Objects.requireNonNull(provider.getId());
        connectActivitySource(workspace, provider);
        long connection = WorkspaceTestFixtures.sourceId(space);
        organization = rows.gitHubOrganization(space, connection, server, "teams-now");
        platform = rows.gitHubTeam(organization, null, "platform", "VISIBLE");
        web = rows.gitHubTeam(organization, platform, "web", "VISIBLE");
        insider = member("insider", WorkspaceRole.MEMBER);
        rows.gitHubMember(platform, insider);
        rows.gitHubMember(web, insider);
        long app = rows.gitHubRepository(server, "teams-now/app");
        rows.gitHubHolds(platform, app);
        rows.connect(
                Tool.GITHUB,
                space,
                connection,
                app,
                insider,
                member("outsider", WorkspaceRole.MEMBER),
                member("admin", WorkspaceRole.ADMIN));
    }

    @Test
    void shouldOfferATeamOnlyToWhoeverPeopleShowsItsMembers() {
        long shut = rows.gitHubTeam(organization, null, "shut", "SECRET");
        rows.gitHubMember(shut, insider);

        assertThat(offered("insider")).containsExactlyInAnyOrder(key(platform), key(web), key(shut));
        assertThat(JsonPath.<List<String>>read(
                        read("insider"), "$[*].people.teams[?(@.key=='" + key(web) + "')].parentKey"))
                .containsExactly(key(platform));
        assertThat(offered("outsider"))
                .as("the outsider can open the repository of the team, but is not in it")
                .isEmpty();
        assertThat(offered("admin"))
                .as("GitHub keeps a secret team from everybody outside it, also from an admin of the workspace")
                .containsExactlyInAnyOrder(key(platform), key(web));
        for (long team : new long[] {platform, web, shut}) {
            status("insider", key(team), 200);
            status("outsider", key(team), 404);
        }
        status("admin", key(shut), 404);
        status("insider", key(999_999_999), 404);
        status("insider", "platform", 404);
        status("insider", "gitlab.group." + platform, 404);
    }

    @Test
    void shouldLeaveOutAHiddenTeamAndEverythingInsideItUntilItIsShownAgain() {
        for (boolean hidden : new boolean[] {true, true, false}) {
            rows.gitHubHides(space, platform, hidden);
            for (String reader : List.of("insider", "admin")) {
                assertThat(offered(reader))
                        .as("%s, hidden: %s", reader, hidden)
                        .containsExactlyInAnyOrderElementsOf(hidden ? List.of() : List.of(key(platform), key(web)));
                for (long team : new long[] {platform, web}) status(reader, key(team), hidden ? 404 : 200);
            }
        }
    }

    @Test
    void shouldEndTheOfferWhenTheReaderLeavesTheTeam() {
        jdbc.update("DELETE FROM github.team_member WHERE team_id = ? AND user_id = ?", web, insider.getId());

        assertThat(offered("insider")).containsExactly(key(platform));
        status("insider", key(web), 404);
    }

    @Test
    void shouldNotFindATeamOfAnotherWorkspace() {
        var other = createWorkspace("teams-b", "Other", "elsewhere", AccountType.ORG, persistUser("other-owner"));
        connectActivitySource(other, ensureGitHubProvider());
        long otherSpace = Objects.requireNonNull(other.getId());
        long elsewhere = rows.gitHubTeam(
                rows.gitHubOrganization(
                        otherSpace,
                        WorkspaceTestFixtures.sourceId(otherSpace),
                        Objects.requireNonNull(ensureGitHubProvider().getId()),
                        "elsewhere"),
                null,
                "elsewhere",
                "VISIBLE");
        rows.gitHubMember(elsewhere, insider);

        assertThat(offered("insider")).doesNotContain(key(elsewhere));
        status("insider", key(elsewhere), 404);
    }

    private static String key(long team) {
        return "github.team." + team;
    }

    private List<String> offered(String reader) {
        return JsonPath.read(read(reader), "$[*].people.teams[*].key");
    }

    private String read(String reader) {
        return Objects.requireNonNull(ask(reader, "")
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void status(String reader, String team, int status) {
        ask(reader, "?team=" + team).expectStatus().isEqualTo(status).expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec ask(String reader, String question) {
        long account = accountId(userRepository
                .findByLoginAndProviderId(
                        reader, Objects.requireNonNull(ensureGitHubProvider().getId()))
                .orElseThrow());
        return http.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/activity/by-source" + question)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private User member(String login, WorkspaceRole role) {
        var user = persistUser(login);
        ensureMembership(workspace, user, role);
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        account.claim();
        accountRepository.saveAndFlush(account);
        return user;
    }
}
