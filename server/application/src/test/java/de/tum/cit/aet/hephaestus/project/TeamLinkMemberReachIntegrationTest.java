package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.consent.ConsentService;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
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
 * What a person whom a team join link admitted to the workspace reads beyond their team. Each answer is the answer of
 * a {@code MEMBER} whom an admin added: the link gives no access of its own. The pins record today's behaviour for a
 * member, so a change to what a member reads shows up here as well.
 */
class TeamLinkMemberReachIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private ConsentService consents;

    private Workspace course;
    private long newcomer;
    private long student;
    private long classmate;
    private long hidden;
    private long former;
    private UUID cups;
    private UUID mugs;

    @BeforeEach
    void setUp() {
        var rows = new TeamProjectRows(jdbc);
        Workspace unsaved = WorkspaceTestFixtures.activeWorkspace(
                "reach-" + UUID.randomUUID().toString().substring(0, 8));
        unsaved.setPublicActivityEnabled(false);
        course = workspaces.save(unsaved);
        long workspace = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspace, true);
        member("Ada Admin", WorkspaceRole.ADMIN);
        student = member("Stu Student", WorkspaceRole.MEMBER);
        classmate = member("Cam Classmate", WorkspaceRole.MEMBER);
        hidden = member("Hal Hidden", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE membership SET hidden = true WHERE workspace_id = ? AND account_id = ?", workspace, hidden);
        former = member("Fay Former", WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace, former);
        cups = rows.team(workspace, "Cups", student);
        mugs = rows.team(workspace, "Mugs", classmate);
        String token = teamProjects.createJoinLink(workspace, cups, null).link().token();
        newcomer = person("Nia Newcomer");
        client.post()
                .uri("/workspaces/{slug}/team-projects/joins", course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(newcomer)))
                .bodyValue(Map.of("token", token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldReadOwnTeamsReviewsAndNotAnotherTeamsAsAMemberAddedByAnAdminDoes() {
        for (long reader : List.of(newcomer, student)) {
            get(reader, "/team-projects/" + cups + "/reviews")
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            get(reader, "/team-projects/" + mugs + "/reviews")
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldNotListTheWorkspacesTeamsAsAMemberAddedByAnAdminDoesNot() {
        for (long reader : List.of(newcomer, student)) {
            get(reader, "/admin/team-projects").expectStatus().isForbidden().expectBody(Void.class);
        }
    }

    /**
     * Today a member reads the whole member list: every other member with their role, and also a hidden member and a
     * former member with the date they left. A person admitted by a link reads the same.
     */
    @Test
    void shouldReadTheWholeMemberListAsAMemberAddedByAnAdminDoes() {
        var byNewcomer = members(newcomer);
        var byStudent = members(student);

        assertThat(byNewcomer.keySet()).containsAll(List.of(student, classmate, hidden, former, newcomer));
        assertThat(byNewcomer.keySet()).isEqualTo(byStudent.keySet());
        assertThat(byNewcomer.get(classmate)).containsEntry("role", "MEMBER");
        assertThat(byNewcomer.get(hidden)).containsEntry("hidden", true);
        assertThat(Objects.requireNonNull(byNewcomer.get(former)).get("leftAt")).isNotNull();
    }

    @Test
    void shouldReadTheReviewedPracticesAndNotTheCatalogAsAMemberAddedByAnAdminDoes() {
        for (long reader : List.of(newcomer, student)) {
            get(reader, "/practices/reviewed").expectStatus().isOk().expectBody(Void.class);
            get(reader, "/practices").expectStatus().isForbidden().expectBody(Void.class);
            get(reader, "/practice-groups").expectStatus().isForbidden().expectBody(Void.class);
        }
    }

    /** The members on the first page, by account id. */
    private Map<Long, Map<String, @Nullable Object>> members(long reader) {
        var page = Objects.requireNonNull(get(reader, "/members?size=100")
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        var byAccount = new LinkedHashMap<Long, Map<String, @Nullable Object>>();
        @SuppressWarnings("unchecked") // the page's content is a JSON array of objects
        var content = (List<Map<String, @Nullable Object>>) Objects.requireNonNull(page.get("content"));
        for (var member : content) {
            @SuppressWarnings("unchecked") // the account reference is a JSON object
            var account = (Map<String, Object>) Objects.requireNonNull(member.get("account"));
            byAccount.put(Long.parseLong(String.valueOf(account.get("id"))), member);
        }
        return byAccount;
    }

    private WebTestClient.ResponseSpec get(long reader, String path) {
        return client.get()
                .uri("/workspaces/{slug}" + path, course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(reader)))
                .exchange();
    }

    private long member(String name, WorkspaceRole role) {
        long account = person(name);
        workspaceMembershipService.createMembership(course, account, role);
        return account;
    }

    /** An account that accepted the transparency notice, as every person does at first login before any page loads. */
    private long person(String name) {
        return consented(id(persistAccount(name)));
    }

    private long consented(long account) {
        var status = consents.status(account);
        String organization = status.researchOrganization();
        consents.completeFirstLogin(
                account,
                new ConsentService.FirstLoginConsentDTO(
                        status.noticeVersion(), true, organization == null ? null : false, organization));
        return account;
    }

    private static String token(long account) {
        return "mock-jwt-member-" + account;
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }
}
