package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectViewMemberDTO;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A team project as its readers see it, and the reader's own team projects. One test per row of the pull request's
 * case table: who reads, who gets the one refusal, and that a read writes nothing.
 */
class TeamProjectReadIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String TEAM = "/workspaces/{slug}/team-projects/{team}";
    private static final String MINE = "/workspaces/{slug}/team-projects/mine";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TeamProjectService teamProjects;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long admin;
    private long ada;
    private long grace;
    private long alan;
    private UUID cups;
    private UUID mugs;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        course = course("read");
        workspace = Objects.requireNonNull(course.getId());
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
        ada = member(course, "Ada Lovelace", WorkspaceRole.MEMBER);
        grace = member(course, "Grace Hopper", WorkspaceRole.MEMBER);
        alan = member(course, "Alan Turing", WorkspaceRole.MEMBER);
        cups = rows.team(workspace, "Cups", grace, ada);
        mugs = rows.team(workspace, "Mugs", alan);
    }

    @Test
    void aMemberReadsTheTeamWithItsCurrentMembersNamesOnly() {
        teamProjects.addMember(workspace, cups, alan);
        teamProjects.removeMember(workspace, cups, alan);

        var body = Objects.requireNonNull(read(ada, cups)
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<LinkedHashMap<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        var view = Objects.requireNonNull(read(ada, cups)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectViewDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(view)
                .isEqualTo(new TeamProjectViewDTO(
                        cups,
                        "Cups",
                        List.of(
                                new TeamProjectViewMemberDTO("Ada Lovelace"),
                                new TeamProjectViewMemberDTO("Grace Hopper"))));
        assertThat(body).containsOnlyKeys("id", "name", "members");
        assertThat(String.valueOf(body.get("members")))
                .doesNotContain("accountId", "login", "avatarUrl", "role", "joinedAt");
    }

    @Test
    void aMemberWhoWasRemovedGetsTheRefusal() {
        teamProjects.removeMember(workspace, cups, ada);

        assertThat(refusal(read(ada, cups))).isEqualTo(refusal(read(admin, UUID.randomUUID())));
    }

    @Test
    void aMemberOfAnotherTeamGetsTheRefusal() {
        assertThat(refusal(read(alan, cups))).isEqualTo(refusal(read(alan, UUID.randomUUID())));
    }

    @Test
    void aWorkspaceAdminReadsATeamOnlyAsItsMember() {
        // ADR 0167 (amended 12-07): membership is the only gate. The admin console lists the teams for administration.
        assertThat(refusal(read(admin, mugs))).isEqualTo(refusal(read(admin, UUID.randomUUID())));

        teamProjects.addMember(workspace, mugs, admin);
        var view = Objects.requireNonNull(read(admin, mugs)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectViewDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(view.members())
                .containsExactlyInAnyOrder(
                        new TeamProjectViewMemberDTO("Alan Turing"), new TeamProjectViewMemberDTO("Ada Admin"));
    }

    @Test
    void aTeamOfAnotherWorkspaceGetsTheRefusal() {
        Workspace other = course("other");
        long otherId = Objects.requireNonNull(other.getId());
        workspaceMembershipService.createMembership(other, ada, WorkspaceRole.MEMBER);
        UUID theirs = rows.team(otherId, "Theirs", ada);

        assertThat(refusal(read(ada, theirs))).isEqualTo(refusal(read(ada, UUID.randomUUID())));
        assertThat(mine(ada)).extracting(TeamProjectRefDTO::id).containsExactly(cups);
    }

    @Test
    void aRemovedTeamGetsTheRefusal() {
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", cups);

        assertThat(refusal(read(ada, cups))).isEqualTo(refusal(read(ada, UUID.randomUUID())));
        assertThat(refusal(read(admin, cups))).isEqualTo(refusal(read(admin, UUID.randomUUID())));
        assertThat(mine(ada)).isEmpty();
    }

    @Test
    void bothReadsAnswerNotFoundWhileTeamMentoringIsOff() {
        rows.teamMentoring(workspace, false);

        assertThat(refusal(read(ada, cups))).isEqualTo(refusal(read(ada, UUID.randomUUID())));
        client.get()
                .uri(MINE, course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(ada)))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void anUnknownTeamGetsTheRefusal() {
        var unknown = refusal(read(ada, UUID.randomUUID()));

        assertThat(unknown).containsEntry("status", 404);
        assertThat(String.valueOf(unknown)).doesNotContain("Cups", "Mugs");
    }

    @Test
    void mineListsOnlyTheReadersOwnTeamsByNameAlsoForAnAdmin() {
        UUID bowls = rows.team(workspace, "bowls", ada);
        rows.team(workspace, "Plates", admin);

        assertThat(mine(ada))
                .containsExactly(new TeamProjectRefDTO(bowls, "bowls"), new TeamProjectRefDTO(cups, "Cups"));
        assertThat(mine(admin)).extracting(TeamProjectRefDTO::name).containsExactly("Plates");
        assertThat(mine(alan)).containsExactly(new TeamProjectRefDTO(mugs, "Mugs"));
    }

    @Test
    void aReadChangesNoRow() {
        var before = snapshot();

        read(ada, cups).expectStatus().isOk();
        read(admin, mugs).expectStatus().isNotFound();
        read(alan, cups).expectStatus().isNotFound();
        mine(ada);
        mine(admin);

        assertThat(snapshot()).isEqualTo(before);
    }

    private WebTestClient.ResponseSpec read(long account, UUID teamId) {
        return client.get()
                .uri(TEAM, course.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange();
    }

    private List<TeamProjectRefDTO> mine(long account) {
        return Objects.requireNonNull(client.get()
                .uri(MINE, course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<TeamProjectRefDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    /** The parts of the problem that could tell one refusal from another; its instance names the requested path. */
    private static Map<String, Object> refusal(WebTestClient.ResponseSpec response) {
        var body = Objects.requireNonNull(response.expectStatus()
                .isNotFound()
                .expectBody(new ParameterizedTypeReference<LinkedHashMap<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        body.keySet().retainAll(List.of("type", "title", "status", "detail"));
        return body;
    }

    /** Every row that a read could touch: the teams, their members, their links and the staff audit trail. */
    private List<List<Map<String, @Nullable Object>>> snapshot() {
        return List.of(
                jdbc.queryForList("SELECT * FROM project_team WHERE workspace_id = ? ORDER BY id", workspace),
                jdbc.queryForList("SELECT * FROM project_team_member WHERE workspace_id = ? ORDER BY id", workspace),
                jdbc.queryForList(
                        "SELECT l.* FROM project_team_join_link l JOIN project_team t ON t.id = l.team_id"
                                + " WHERE t.workspace_id = ? ORDER BY l.team_id",
                        workspace),
                jdbc.queryForList("SELECT * FROM config_audit_event WHERE workspace_id = ? ORDER BY id", workspace));
    }

    private Workspace course(String name) {
        Workspace unsaved = WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8));
        unsaved.setPublicActivityEnabled(false);
        Workspace saved = workspaces.save(unsaved);
        rows.teamMentoring(Objects.requireNonNull(saved.getId()), true);
        return saved;
    }

    private long member(Workspace in, String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(in, account, role);
        return account;
    }

    private static String token(long account) {
        return "mock-jwt-member-" + account;
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }
}
