package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinLinkDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A team project's join link: staff make, read and revoke it, and a member sees where it leads, joins and leaves. */
class TeamProjectJoinIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String LINK = "/workspaces/{slug}/admin/team-projects/{team}/join-link";
    private static final String TOKEN = "[A-Za-z0-9_-]{43}";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private TeamProjectService teamProjects;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long admin;
    private long student;
    private UUID team;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        course = course("join");
        workspace = Objects.requireNonNull(course.getId());
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
        student = member(course, "Stu Student", WorkspaceRole.MEMBER);
        team = rows.team(workspace, "Cups");
    }

    @Test
    void shouldMakeOneLinkReadItAgainAndRecordItWithoutTheToken() {
        var made = link(HttpMethod.POST, admin, team)
                .expectStatus()
                .isCreated()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();
        var link = Objects.requireNonNull(made);

        var again = link(HttpMethod.POST, admin, team)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();
        var read = link(HttpMethod.GET, admin, team)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(link.token()).matches(TOKEN);
        assertThat(again).isEqualTo(link);
        assertThat(read).isEqualTo(link);
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "createJoinLink");
        assertThat(rows.audit(team)).singleElement().satisfies(row -> {
            assertThat(row)
                    .containsEntry("action", "UPDATED")
                    .containsEntry("old_value", "{\"name\":\"Cups\",\"memberCount\":0}");
            assertThat(String.valueOf(row.get("new_value")))
                    .startsWith("{\"name\":\"Cups\",\"memberCount\":0,\"joinLinkCreatedAt\":")
                    .doesNotContain(link.token());
        });
        link(HttpMethod.GET, admin, rows.team(workspace, "Mugs"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldRevokeTheLinkOnceAndStopIt() {
        String token = madeLink();

        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);
        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);

        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "revokeJoinLink");
        assertThat(links(team)).isZero();
        assertThat(rows.audit(team))
                .extracting(row -> row.get("new_value"))
                .last()
                .isEqualTo("{\"name\":\"Cups\",\"memberCount\":0}");
        assertThat(rows.audit(team)).hasSize(2);
        join(student, token).expectStatus().isNotFound().expectBody(Void.class);
        UUID removed = rows.team(workspace, "Plates");
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        for (UUID missing : List.of(removed, UUID.randomUUID())) {
            link(HttpMethod.DELETE, admin, missing).expectStatus().isNotFound().expectBody(Void.class);
            link(HttpMethod.POST, admin, missing).expectStatus().isNotFound().expectBody(Void.class);
        }
    }

    @Test
    void shouldKeepTheLinkFromMembersAndOutsiders() {
        long outsider = id(persistAccount("Oz Outsider"));
        for (var method : List.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.DELETE)) {
            link(method, student, team).expectStatus().isForbidden().expectBody(Void.class);
            link(method, outsider, team).expectStatus().isNotFound().expectBody(Void.class);
        }
        assertThat(links(team)).isZero();
    }

    @Test
    void shouldAnswerNotFoundWhileTeamMentoringIsOffAndInAPersonalSpace() {
        String token = madeLink();
        rows.teamMentoring(workspace, false);

        for (var method : List.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.DELETE)) {
            link(method, admin, team).expectStatus().isNotFound().expectBody(Void.class);
        }
        preview(student, token).expectStatus().isNotFound().expectBody(Void.class);
        join(student, token).expectStatus().isNotFound().expectBody(Void.class);
        leave(student, team).expectStatus().isNotFound().expectBody(Void.class);

        long owner = id(persistAccount("Pat Personal"));
        long space = PersonalSpaceFixtures.insert(jdbc, owner);
        rows.teamMentoring(space, true);
        Workspace personal = workspaces.findById(space).orElseThrow();
        client.post()
                .uri("/workspaces/{slug}/team-projects/joins", personal.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(owner)))
                .bodyValue(Map.of("token", token))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldJoinThroughTheLinkAndSaySo() {
        String token = madeLink();
        int audited = rows.audit(team).size();
        Instant before = rows.databaseTime();

        var joined = joined(student, token);

        assertThat(joined.teamId()).isEqualTo(team);
        assertThat(joined.name()).isEqualTo("Cups");
        assertThat(joined.joinedAt()).isBetween(before, rows.databaseTime());
        assertThat(joined.disclosures())
                .containsExactly(
                        TeamProjectDisclosure.TEAM_HISTORY_IS_SHARED,
                        TeamProjectDisclosure.COURSE_AI_RULE,
                        TeamProjectDisclosure.PERSONAL_CONVERSATIONS_STAY_PRIVATE);
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(rows.audit(team)).hasSize(audited);
    }

    @Test
    void shouldAnswerTheSameMembershipWhenJoiningAgain() {
        String token = madeLink();
        var first = joined(student, token);

        var again = joined(student, token);

        assertThat(again).isEqualTo(first);
        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldShowWhereTheLinkLeadsAndWriteNothing() {
        String token = madeLink();
        int audited = rows.audit(team).size();

        var shown = preview(student, token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinPreviewDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(shown)
                .isEqualTo(new TeamProjectJoinPreviewDTO(team, "Cups", List.of(TeamProjectDisclosure.values())));
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
    }

    @Test
    void shouldGiveEveryLinkThatLeadsNowhereTheSameAnswer() {
        String revoked = madeLink();
        teamProjects.revokeJoinLink(workspace, team);
        UUID removed = rows.team(workspace, "Plates");
        String ofRemoved =
                teamProjects.createJoinLink(workspace, removed).link().token();
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        Workspace neighbour = course("neighbour");
        long neighbourWorkspace = Objects.requireNonNull(neighbour.getId());
        UUID theirs = rows.team(neighbourWorkspace, "Cups");
        String ofNeighbour =
                teamProjects.createJoinLink(neighbourWorkspace, theirs).link().token();
        String unknown = "A".repeat(43);
        long operator = id(persistInstanceAdmin("Ines Instance"));

        var refusals = new ArrayList<Map<String, Object>>();
        for (String token : List.of(revoked, ofRemoved, ofNeighbour, unknown)) {
            refusals.add(refusal(join(student, token)));
            refusals.add(refusal(preview(student, token)));
        }
        String live = teamProjects.createJoinLink(workspace, team).link().token();
        refusals.add(refusal(join(operator, "mock-jwt-admin-", live)));

        assertThat(refusals).containsOnly(refusals.getFirst());
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.members(removed)).isEmpty();
        assertThat(rows.members(theirs)).isEmpty();
    }

    @Test
    void shouldRefuseEveryPersonWhoCannotJoinWithTheSameAnswer() {
        String token = madeLink();
        long left = member(course, "Lee Left", WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace, left);
        long stranger = id(persistAccount("Sam Stranger"));
        long blocked = member(course, "Bea Blocked", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
        long deleting = member(course, "Dee Deleting", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", deleting);
        long unclaimed =
                id(accountRepository.save(AccountFixtures.withStatus("Uma Unclaimed", Account.Status.UNCLAIMED)));
        workspaceMembershipService.createMembership(course, unclaimed, WorkspaceRole.MEMBER);
        long erased = member(course, "Eve Erased", WorkspaceRole.MEMBER);
        restrictAsErased(erased);
        String unknownLink = catchThrowableOfType(
                        EntityNotFoundException.class, () -> teamProjects.join(workspace, student, "A".repeat(43)))
                .getMessage();

        for (long account : List.of(left, stranger, blocked, deleting, unclaimed, erased)) {
            assertThatThrownBy(() -> teamProjects.join(workspace, account, token))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage(unknownLink);
        }

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldLeaveByOwnActAndJoinAgainAsANewAct() {
        String token = madeLink();
        var first = joined(student, token);
        int audited = rows.audit(team).size();

        leave(student, team).expectStatus().isNoContent().expectBody(Void.class);
        leave(student, team).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.memberRemovalFacts(workspace, team, student)).isOne();
        assertThat(rows.audit(team)).hasSize(audited);
        var second = joined(student, token);
        assertThat(second.joinedAt()).isAfter(first.joinedAt());
        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRefuseATokenThatIsNoToken() {
        madeLink();
        for (String token : List.of("", "A".repeat(42), "A".repeat(44), "A".repeat(42) + "+")) {
            join(student, token).expectStatus().isBadRequest().expectBody(Void.class);
            preview(student, token).expectStatus().isBadRequest().expectBody(Void.class);
        }
        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldDeleteTheLinkWithItsTeam() {
        madeLink();

        client.delete()
                .uri("/workspaces/{slug}/admin/team-projects/{team}", course.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(links(team)).isZero();
    }

    private String madeLink() {
        return Objects.requireNonNull(link(HttpMethod.POST, admin, team)
                        .expectStatus()
                        .isCreated()
                        .expectBody(TeamProjectJoinLinkDTO.class)
                        .returnResult()
                        .getResponseBody())
                .token();
    }

    private long links(UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_join_link WHERE team_id = ?", Long.class, teamId));
    }

    private TeamProjectJoinDTO joined(long account, String token) {
        return Objects.requireNonNull(join(account, token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec link(HttpMethod method, long account, UUID teamId) {
        return client.method(method)
                .uri(LINK, course.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange();
    }

    private WebTestClient.ResponseSpec preview(long account, String token) {
        return client.post()
                .uri("/workspaces/{slug}/team-projects/join-preview", course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(account)))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private WebTestClient.ResponseSpec join(long account, String token) {
        return join(account, "mock-jwt-member-", token);
    }

    private WebTestClient.ResponseSpec join(long account, String kind, String token) {
        return client.post()
                .uri("/workspaces/{slug}/team-projects/joins", course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(kind + account))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private WebTestClient.ResponseSpec leave(long account, UUID teamId) {
        return client.delete()
                .uri("/workspaces/{slug}/team-projects/{team}/members/me", course.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange();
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

    /** The permanent control that an erasure installs for each of the person's identities before it deletes. */
    private void restrictAsErased(long account) {
        var provider = ensureGitHubProvider();
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + account);
        identity.setTeamKey("");
        identities.save(identity);
        jdbc.update(
                "INSERT INTO identity_restriction(id, provider_id, provider_user_key, team_key, kind)"
                        + " VALUES (gen_random_uuid(), ?, ?, '', 'ERASED')",
                provider.getId(),
                "U" + account);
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
