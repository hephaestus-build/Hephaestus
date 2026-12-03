package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import de.tum.cit.aet.hephaestus.core.auth.consent.ConsentService;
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
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A team project's join link: staff make, read and revoke it, and a signed-in person sees where it leads, joins and
 * leaves. A person who is not a member of the workspace becomes a {@code MEMBER} through it, in the same act.
 */
class TeamProjectJoinIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String LINK = "/workspaces/{slug}/admin/team-projects/{team}/join-link";
    private static final String TOKEN = "[A-Za-z0-9_-]{43}";

    /** What a person who is a member of the workspace already reads before and after a join. */
    private static final List<TeamProjectDisclosure> FOR_A_MEMBER = Arrays.stream(TeamProjectDisclosure.values())
            .filter(disclosure -> disclosure != TeamProjectDisclosure.JOINING_ADDS_WORKSPACE_MEMBERSHIP)
            .toList();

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

    @Autowired
    private TeamProjectJoinService joins;

    @Autowired
    private ConsentService consents;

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
        assertThat(link.expiresAt()).isNull();
        assertThat(again).isEqualTo(link);
        assertThat(read).isEqualTo(link);
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "createJoinLink");
        assertThat(rows.audit(team)).singleElement().satisfies(row -> {
            assertThat(row)
                    .containsEntry("action", "UPDATED")
                    .containsEntry("old_value", "{\"name\":\"Cups\",\"memberCount\":0}");
            assertThat(String.valueOf(row.get("new_value")))
                    .startsWith("{\"name\":\"Cups\",\"memberCount\":0,\"joinLinkCreatedAt\":")
                    .doesNotContain("joinLinkExpiresAt")
                    .doesNotContain(link.token());
        });
        link(HttpMethod.GET, admin, rows.team(workspace, "Mugs"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldMakeALinkThatExpiresAndRecordWhen() {
        Instant expiresAt = rows.databaseTime().plus(Duration.ofDays(14));

        var made = Objects.requireNonNull(makeLink(Map.of("expiresAt", expiresAt.toString()))
                .expectStatus()
                .isCreated()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody());
        var read = link(HttpMethod.GET, admin, team)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();
        var repeated = makeLink(
                        Map.of("expiresAt", expiresAt.plus(Duration.ofDays(1)).toString()))
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(made.expiresAt()).isEqualTo(expiresAt);
        assertThat(read).isEqualTo(made);
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "createJoinLink");
        assertThat(repeated).as("a repeated call answers the link unchanged").isEqualTo(made);
        assertThat(String.valueOf(rows.audit(team).getLast().get("new_value"))).contains("\"joinLinkExpiresAt\":");
    }

    @Test
    void shouldRefuseAnExpiryThatHasPassed() {
        makeLink(Map.of(
                        "expiresAt",
                        rows.databaseTime().minus(Duration.ofMinutes(1)).toString()))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(links(team)).isZero();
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
        long outsider = person("Oz Outsider");
        for (var method : List.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.DELETE)) {
            link(method, student, team).expectStatus().isForbidden().expectBody(Void.class);
            link(method, outsider, team).expectStatus().isNotFound().expectBody(Void.class);
        }
        assertThat(links(team)).isZero();
    }

    /** The two join routes are the only workspace routes that a signed-in person who is not a member reaches. */
    @Test
    void shouldOpenNoOtherWorkspaceRouteToAPersonWhoIsNotAMember() {
        String token = madeLink();
        long outsider = person("Oz Outsider");
        String slug = course.getWorkspaceSlug();
        var notMember = notMember(outsider);

        var answers = new ArrayList<Map<String, Object>>();
        answers.add(refusal(request(HttpMethod.GET, outsider, "/workspaces/{slug}/members/me", slug)));
        answers.add(refusal(request(HttpMethod.GET, outsider, "/workspaces/{slug}/team-projects/join-preview", slug)));
        answers.add(refusal(request(HttpMethod.PUT, outsider, "/workspaces/{slug}/team-projects/joins", slug)));
        answers.add(refusal(client.post()
                .uri("/workspaces/{slug}/team-projects/joins/", slug)
                .headers(headers -> headers.setBearerAuth(token(outsider)))
                .bodyValue(Map.of("token", token))
                .exchange()));
        answers.add(refusal(request(
                HttpMethod.DELETE, outsider, "/workspaces/{slug}/team-projects/" + team + "/members/me", slug)));
        answers.add(refusal(request(HttpMethod.GET, outsider, "/workspaces/{slug}/admin/team-projects", slug)));
        answers.add(refusal(request(HttpMethod.GET, outsider, "/workspaces/{slug}/practices/reviewed", slug)));
        answers.add(refusal(
                request(HttpMethod.GET, outsider, "/workspaces/{slug}/team-projects/" + team + "/reviews", slug)));

        assertThat(answers).containsOnly(notMember);
        assertThat(membership(outsider)).isNull();
        assertThat(rows.members(team)).isEmpty();
    }

    /**
     * A signed-in person who has not accepted the transparency notice gets the answer that every other route gives a
     * person who is not a member, not the consent gate's own answer, which would tell that the workspace exists.
     */
    @Test
    void shouldAnswerAPersonWhoHasNotAcceptedTheNoticeAsAWorkspaceThatDoesNotExist() {
        String token = madeLink();
        long undecided = id(persistAccount("Una Undecided"));

        var refusals = List.of(refusal(preview(undecided, token)), refusal(join(undecided, token)));

        assertThat(refusals).containsOnly(notMember(undecided));
        assertThat(membership(undecided)).isNull();
        assertThat(rows.members(team)).isEmpty();
        consented(undecided);
        preview(undecided, token).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundWhileTeamMentoringIsOffAndInAPersonalSpace() {
        String token = madeLink();
        long outsider = person("Oz Outsider");
        rows.teamMentoring(workspace, false);

        for (var method : List.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.DELETE)) {
            link(method, admin, team).expectStatus().isNotFound().expectBody(Void.class);
        }
        for (long account : List.of(student, outsider)) {
            preview(account, token).expectStatus().isNotFound().expectBody(Void.class);
            join(account, token).expectStatus().isNotFound().expectBody(Void.class);
        }
        leave(student, team).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(membership(outsider)).isNull();

        long owner = person("Pat Personal");
        long space = PersonalSpaceFixtures.insert(jdbc, owner);
        rows.teamMentoring(space, true);
        Workspace personal = workspaces.findById(space).orElseThrow();
        for (long account : List.of(owner, outsider)) {
            client.post()
                    .uri("/workspaces/{slug}/team-projects/joins", personal.getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth(token(account)))
                    .bodyValue(Map.of("token", token))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(rows.members(team)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Long.class,
                        space,
                        outsider))
                .isZero();
    }

    @Test
    void shouldAdmitNoOneToAWorkspaceThatIsNotActive() {
        String token = madeLink();
        long outsider = person("Oz Outsider");
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        var notMember = notMember(outsider);

        var refusals = List.of(
                refusal(preview(outsider, token)), refusal(join(outsider, token)), refusal(join(student, token)));

        assertThat(refusals).containsOnly(notMember);
        assertThat(membership(outsider)).isNull();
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
        assertThat(joined.disclosures()).isEqualTo(FOR_A_MEMBER);
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(rows.audit(team)).hasSize(audited);
    }

    @Test
    void shouldMakeAPersonWhoIsNotAMemberAWorkspaceMemberAndATeamMember() {
        String token = madeLink();
        long newcomer = person("Nia Newcomer");
        Instant before = rows.databaseTime();

        var joined = joined(newcomer, token);

        assertThat(joined.teamId()).isEqualTo(team);
        assertThat(joined.disclosures()).containsExactly(TeamProjectDisclosure.values());
        assertThat(membership(newcomer))
                .isNotNull()
                .containsEntry("role", "MEMBER")
                .containsEntry("left_at", null)
                .containsEntry("hidden", false);
        var joinedWorkspace = (Timestamp) Objects.requireNonNull(
                Objects.requireNonNull(membership(newcomer)).get("joined_at"));
        assertThat(joinedWorkspace.toInstant()).isAfterOrEqualTo(before.minusSeconds(1));
        assertThat(rows.members(team)).containsExactly(newcomer);
        request(HttpMethod.GET, newcomer, "/workspaces/{slug}/members/me", course.getWorkspaceSlug())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.role")
                .isEqualTo("MEMBER");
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
    void shouldMakeOneWorkspaceMembershipWhenAPersonWhoWasNotAMemberJoinsAgain() {
        String token = madeLink();
        long newcomer = person("Nia Newcomer");
        var first = joined(newcomer, token);
        var joinedWorkspace = Objects.requireNonNull(membership(newcomer)).get("joined_at");

        var again = joined(newcomer, token);

        assertThat(again.teamId()).isEqualTo(first.teamId());
        assertThat(again.joinedAt()).isEqualTo(first.joinedAt());
        assertThat(again.disclosures()).as("the person is a member now").isEqualTo(FOR_A_MEMBER);
        assertThat(Objects.requireNonNull(membership(newcomer)).get("joined_at"))
                .isEqualTo(joinedWorkspace);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Long.class,
                        workspace,
                        newcomer))
                .isOne();
        assertThat(rows.members(team)).containsExactly(newcomer);
    }

    @Test
    void shouldNeverGrantAStaffRoleAndKeepTheRoleAMemberHas() {
        String token = madeLink();
        long owner = member(course, "Olu Owner", WorkspaceRole.OWNER);
        long newcomer = person("Nia Newcomer");
        long operator = consented(id(persistInstanceAdmin("Ines Instance")));
        var before = staff(admin, owner, student);

        joined(admin, token);
        joined(owner, token);
        joined(student, token);
        joined(newcomer, token);
        join(operator, "mock-jwt-admin-", token).expectStatus().isOk().expectBody(Void.class);

        assertThat(staff(admin, owner, student)).isEqualTo(before);
        assertThat(membership(newcomer)).containsEntry("role", "MEMBER");
        assertThat(membership(operator))
                .as("an instance admin joins as a person")
                .containsEntry("role", "MEMBER");
        assertThat(rows.members(team)).containsExactlyInAnyOrder(admin, owner, student, newcomer, operator);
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

        assertThat(shown).isEqualTo(new TeamProjectJoinPreviewDTO(team, "Cups", FOR_A_MEMBER));
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
    }

    @Test
    void shouldTellAPersonWhoIsNotAMemberThatJoiningAddsTheWorkspaceAndWriteNothing() {
        String token = madeLink();
        long newcomer = person("Nia Newcomer");
        int audited = rows.audit(team).size();

        var shown = preview(newcomer, token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinPreviewDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(shown)
                .isEqualTo(new TeamProjectJoinPreviewDTO(team, "Cups", List.of(TeamProjectDisclosure.values())));
        assertThat(Objects.requireNonNull(shown).disclosures())
                .startsWith(TeamProjectDisclosure.JOINING_ADDS_WORKSPACE_MEMBERSHIP)
                .contains(TeamProjectDisclosure.LEAVING_KEEPS_PAST_CONTRIBUTIONS);
        assertThat(membership(newcomer)).isNull();
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
    }

    /**
     * Every link that leads nowhere, and every workspace that the caller may not join, gets the answer of a workspace
     * that does not exist: the same as a person who is not a member gets on any other route of the workspace. So the
     * two open routes tell nothing about which workspaces exist.
     */
    @Test
    void shouldGiveEveryLinkThatLeadsNowhereTheSameAnswer() {
        String revoked = madeLink();
        teamProjects.revokeJoinLink(workspace, team);
        UUID removed = rows.team(workspace, "Plates");
        String ofRemoved =
                teamProjects.createJoinLink(workspace, removed, null).link().token();
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        UUID lapsed = rows.team(workspace, "Bowls");
        String expired = teamProjects
                .createJoinLink(workspace, lapsed, rows.databaseTime().plus(Duration.ofDays(1)))
                .link()
                .token();
        jdbc.update(
                "UPDATE project_team_join_link SET expires_at = clock_timestamp() - interval '1 second'"
                        + " WHERE team_id = ?",
                lapsed);
        Workspace neighbour = course("neighbour");
        long neighbourWorkspace = Objects.requireNonNull(neighbour.getId());
        UUID theirs = rows.team(neighbourWorkspace, "Cups");
        String ofNeighbour = teamProjects
                .createJoinLink(neighbourWorkspace, theirs, null)
                .link()
                .token();
        String unknown = "A".repeat(43);
        long newcomer = person("Nia Newcomer");

        var refusals = new ArrayList<Map<String, Object>>();
        refusals.add(notMember(newcomer));
        for (String token : List.of(revoked, ofRemoved, expired, ofNeighbour, unknown)) {
            for (long account : List.of(student, newcomer)) {
                refusals.add(refusal(join(account, token)));
                refusals.add(refusal(preview(account, token)));
            }
        }

        assertThat(refusals).containsOnly(refusals.getFirst());
        assertThat(membership(newcomer)).isNull();
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.members(removed)).isEmpty();
        assertThat(rows.members(lapsed)).isEmpty();
        assertThat(rows.members(theirs)).isEmpty();
    }

    @Test
    void shouldRefuseEveryPersonWhoCannotJoinWithTheSameAnswer() {
        String token = madeLink();
        long left = member(course, "Lee Left", WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace, left);
        long blocked = member(course, "Bea Blocked", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
        long blockedOutsider = person("Bo Blocked");
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blockedOutsider);
        long deleting = member(course, "Dee Deleting", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", deleting);
        long deletingOutsider = person("Del Deleting");
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", deletingOutsider);
        long unclaimed =
                id(accountRepository.save(AccountFixtures.withStatus("Uma Unclaimed", Account.Status.UNCLAIMED)));
        workspaceMembershipService.createMembership(course, unclaimed, WorkspaceRole.MEMBER);
        long unclaimedOutsider =
                id(accountRepository.save(AccountFixtures.withStatus("Ulf Unclaimed", Account.Status.UNCLAIMED)));
        long erased = member(course, "Eve Erased", WorkspaceRole.MEMBER);
        restrictAsErased(erased);
        long erasedOutsider = person("Edd Erased");
        restrictAsErased(erasedOutsider);
        String unknownLink = catchThrowableOfType(
                        EntityNotFoundException.class, () -> joins.join(workspace, student, "A".repeat(43)))
                .getMessage();
        var before = new LinkedHashMap<Long, @Nullable Map<String, @Nullable Object>>();
        for (long account : List.of(left, blockedOutsider, deletingOutsider, unclaimedOutsider, erasedOutsider)) {
            before.put(account, membership(account));
        }

        for (long account : List.of(
                left,
                blocked,
                blockedOutsider,
                deleting,
                deletingOutsider,
                unclaimed,
                unclaimedOutsider,
                erased,
                erasedOutsider)) {
            assertThatThrownBy(() -> joins.join(workspace, account, token))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage(unknownLink);
        }

        assertThat(rows.members(team)).isEmpty();
        for (var entry : before.entrySet()) {
            assertThat(membership(entry.getKey())).isEqualTo(entry.getValue());
        }
    }

    /**
     * An admin's removal keeps the membership row with its end, and the link does not bring the person back: only an
     * admin's new role, or the provider's roster where the workspace has one, does.
     */
    @Test
    void shouldRefuseAPersonWhomAnAdminRemovedFromTheWorkspace() {
        String token = madeLink();
        long removed = member(course, "Rae Removed", WorkspaceRole.MEMBER);
        client.delete()
                .uri("/workspaces/{slug}/members/{account}", course.getWorkspaceSlug(), removed)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Void.class);
        var afterRemoval = membership(removed);
        var notMember = notMember(removed);

        var refusals = List.of(refusal(preview(removed, token)), refusal(join(removed, token)));

        assertThat(afterRemoval).isNotNull();
        assertThat(Objects.requireNonNull(afterRemoval).get("left_at")).isNotNull();
        assertThat(refusals).containsOnly(notMember);
        assertThat(membership(removed)).isEqualTo(afterRemoval);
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
    void shouldKeepTheWorkspaceMembershipOfAPersonWhoLeavesTheTeam() {
        String token = madeLink();
        long newcomer = person("Nia Newcomer");
        joined(newcomer, token);
        var admitted = membership(newcomer);

        leave(newcomer, team).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.members(team)).isEmpty();
        assertThat(membership(newcomer)).isEqualTo(admitted).containsEntry("left_at", null);
        var again = joined(newcomer, token);
        assertThat(again.disclosures()).isEqualTo(FOR_A_MEMBER);
        assertThat(rows.members(team)).containsExactly(newcomer);
    }

    @Test
    void shouldRefuseATokenThatIsNoToken() {
        madeLink();
        long newcomer = person("Nia Newcomer");
        for (String token : List.of("", "A".repeat(42), "A".repeat(44), "A".repeat(42) + "+")) {
            for (long account : List.of(student, newcomer)) {
                join(account, token).expectStatus().isBadRequest().expectBody(Void.class);
                preview(account, token).expectStatus().isBadRequest().expectBody(Void.class);
            }
        }
        assertThat(rows.members(team)).isEmpty();
        assertThat(membership(newcomer)).isNull();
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

    private WebTestClient.ResponseSpec makeLink(Map<String, Object> body) {
        return client.post()
                .uri(LINK, course.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .bodyValue(body)
                .exchange();
    }

    private long links(UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_join_link WHERE team_id = ?", Long.class, teamId));
    }

    /** The account's membership row in the course, or null when it has none. */
    private @Nullable Map<String, @Nullable Object> membership(long account) {
        var found = jdbc.queryForList(
                "SELECT role, role_source, hidden, joined_at, left_at FROM membership"
                        + " WHERE workspace_id = ? AND account_id = ?",
                workspace,
                account);
        return found.isEmpty() ? null : new LinkedHashMap<>(found.getFirst());
    }

    private List<Map<String, @Nullable Object>> staff(long... accounts) {
        return Arrays.stream(accounts)
                .mapToObj(account -> Objects.requireNonNull(membership(account)))
                .toList();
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

    private WebTestClient.ResponseSpec request(HttpMethod method, long account, String uri, String slug) {
        return client.method(method)
                .uri(uri, slug)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange();
    }

    /** What a person who is not a member gets on a workspace route: the answer to a workspace that does not exist. */
    private Map<String, Object> notMember(long account) {
        return refusal(request(HttpMethod.GET, account, "/workspaces/{slug}/members", course.getWorkspaceSlug()));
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
        long account = person(name);
        workspaceMembershipService.createMembership(in, account, role);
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
