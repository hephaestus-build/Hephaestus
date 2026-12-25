package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinLinkDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinWorkspaceDTO;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A team project's join link: staff make, read and revoke it, and a signed-in person sees where it leads, joins the
 * team, and the workspace too when they are not a member of it yet. The methods name the rows of the case table in
 * LF-BUILD-1 (P, J, G); the removal blocks (B) are in {@link TeamJoinBlockIntegrationTest}, and the joins beside
 * another writer (J7, J8, B6) in {@link TeamProjectLockIntegrationTest}.
 */
class TeamProjectJoinIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String LINK = "/workspaces/{slug}/admin/team-projects/{team}/join-link";
    private static final String JOIN = "/team-project-joins/{slug}";
    private static final String TOKEN = "[A-Za-z0-9_-]{43}";
    private static final List<TeamProjectDisclosure> TEAM_FACTS = List.of(
            TeamProjectDisclosure.TEAM_HISTORY_IS_SHARED,
            TeamProjectDisclosure.TEAM_AI_RULE,
            TeamProjectDisclosure.PERSONAL_CONVERSATIONS_STAY_PRIVATE);
    private static final List<TeamProjectDisclosure> NEW_MEMBER_FACTS = List.of(
            TeamProjectDisclosure.JOINING_MAKES_YOU_A_WORKSPACE_MEMBER,
            TeamProjectDisclosure.TEAM_HISTORY_IS_SHARED,
            TeamProjectDisclosure.TEAM_AI_RULE,
            TeamProjectDisclosure.PERSONAL_CONVERSATIONS_STAY_PRIVATE);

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
    private WorkspaceLifecycleService lifecycle;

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
        assertThat(link.onlyCurrentMembersCanJoin()).isFalse();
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
    void shouldRevokeTheLinkAndLetAMemberLeaveWhileTeamMentoringIsOff() {
        madeLink();
        UUID mugs = rows.team(workspace, "Mugs", student);
        rows.teamMentoring(workspace, false);

        link(HttpMethod.POST, admin, team).expectStatus().isNotFound().expectBody(Void.class);
        link(HttpMethod.GET, admin, team).expectStatus().isOk().expectBody(Void.class);
        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);
        leave(student, mugs).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(links(team)).isZero();
        assertThat(rows.members(mugs)).isEmpty();
    }

    /** P1. */
    @Test
    void shouldShowANonMemberWhereTheLinkLeadsAndThatJoiningMakesThemAMember() {
        String token = madeLink();
        long stranger = id(persistAccount("Sam Stranger"));
        int audited = rows.audit(team).size();

        var shown = previewed(stranger, token);

        assertThat(shown)
                .isEqualTo(new TeamProjectJoinPreviewDTO(
                        team,
                        "Cups",
                        new TeamProjectJoinWorkspaceDTO(course.getWorkspaceSlug(), course.getDisplayName()),
                        NEW_MEMBER_FACTS));
        assertThat(memberships(stranger)).isEmpty();
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
        assertThat(roleAudit(stranger)).isEmpty();
    }

    /** P2. */
    @Test
    void shouldShowACurrentMemberTheTeamWithoutTheMembershipDisclosure() {
        String token = madeLink();
        int audited = rows.audit(team).size();

        var shown = previewed(student, token);

        assertThat(shown)
                .isEqualTo(new TeamProjectJoinPreviewDTO(
                        team,
                        "Cups",
                        new TeamProjectJoinWorkspaceDTO(course.getWorkspaceSlug(), course.getDisplayName()),
                        TEAM_FACTS));
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
    }

    /** P3. */
    @Test
    void shouldAnswerUnauthorizedToACallerWhoIsNotSignedIn() {
        String token = madeLink();
        String csrf = TestAuthUtils.fetchCsrfToken(client);

        for (String path : List.of(JOIN + "/preview", JOIN)) {
            client.post()
                    .uri(path, course.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCsrf(csrf))
                    .bodyValue(Map.of("token", token))
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }

        assertThat(rows.members(team)).isEmpty();
    }

    /** P4: every link that leads nowhere, for a member and for a non-member, on both routes. */
    @Test
    void shouldGiveEveryLinkThatLeadsNowhereTheSameAnswerAndWriteNothing() {
        String revoked = madeLink();
        teamProjects.revokeJoinLink(workspace, team);
        UUID removed = rows.team(workspace, "Plates");
        String ofRemoved =
                teamProjects.createJoinLink(workspace, removed).link().token();
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        Workspace neighbour = course("neighbour");
        String ofNeighbour = linkIn(neighbour);
        String unknown = "A".repeat(43);
        Workspace off = course("off");
        String ofOff = linkIn(off);
        rows.teamMentoring(Objects.requireNonNull(off.getId()), false);
        Workspace suspended = course("suspended");
        String ofSuspended = linkIn(suspended);
        lifecycle.suspendWorkspace(suspended.getWorkspaceSlug());
        Workspace purged = course("purged");
        String ofPurged = linkIn(purged);
        lifecycle.purgeWorkspace(purged.getWorkspaceSlug());
        long owner = id(persistAccount("Pat Personal"));
        long space = PersonalSpaceFixtures.insert(jdbc, owner);
        rows.teamMentoring(space, true);
        Workspace personal = workspaces.findById(space).orElseThrow();
        UUID personalTeam = rows.team(space, "Mine");
        String ofPersonal = (Unique.name("P") + "P".repeat(43)).substring(0, 43);
        jdbc.update(
                "INSERT INTO project_team_join_link(team_id, workspace_id, token, created_at)"
                        + " VALUES (?, ?, ?, clock_timestamp())",
                personalTeam,
                space,
                ofPersonal);
        String live = teamProjects.createJoinLink(workspace, team).link().token();
        long stranger = id(persistAccount("Sam Stranger"));
        int audited = rows.audit(team).size();

        var refusals = new ArrayList<Map<String, Object>>();
        for (long caller : List.of(student, stranger)) {
            for (String token : List.of(revoked, ofRemoved, ofNeighbour, unknown)) {
                refusals.add(refusal(join(caller, course.getWorkspaceSlug(), token)));
                refusals.add(refusal(preview(caller, course.getWorkspaceSlug(), token)));
            }
            for (var elsewhere : List.of(
                    Map.entry("no-such-workspace", live),
                    Map.entry(Objects.requireNonNull(off.getWorkspaceSlug()), ofOff),
                    Map.entry(Objects.requireNonNull(suspended.getWorkspaceSlug()), ofSuspended),
                    Map.entry(Objects.requireNonNull(purged.getWorkspaceSlug()), ofPurged),
                    Map.entry(Objects.requireNonNull(personal.getWorkspaceSlug()), ofPersonal))) {
                refusals.add(refusal(join(caller, elsewhere.getKey(), elsewhere.getValue())));
                refusals.add(refusal(preview(caller, elsewhere.getKey(), elsewhere.getValue())));
            }
        }
        refusals.add(refusal(join(owner, personal.getWorkspaceSlug(), ofPersonal)));

        assertThat(refusals).containsOnly(refusals.getFirst());
        assertThat(memberships(stranger)).isEmpty();
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.members(removed)).isEmpty();
        assertThat(rows.members(personalTeam)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
    }

    @Test
    void shouldStopALinkWhenItExpiresAndReplaceItOnTheNextMake() {
        var first = madeLinkDTO();
        assertThat(first.expiresAt())
                .isCloseTo(first.createdAt().plus(30, ChronoUnit.DAYS), within(1, ChronoUnit.SECONDS));
        var unknown = refusal(join(student, "A".repeat(43)));

        jdbc.update(
                "UPDATE project_team_join_link SET created_at = created_at - interval '31 days',"
                        + " expires_at = expires_at - interval '31 days' WHERE team_id = ?",
                team);

        assertThat(refusal(preview(student, course.getWorkspaceSlug(), first.token())))
                .isEqualTo(unknown);
        assertThat(refusal(join(student, first.token()))).isEqualTo(unknown);
        assertThat(rows.members(team)).isEmpty();
        link(HttpMethod.GET, admin, team).expectStatus().isNotFound().expectBody(Void.class);

        var second = Objects.requireNonNull(link(HttpMethod.POST, admin, team)
                .expectStatus()
                .isCreated()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(second.token()).isNotEqualTo(first.token());
        assertThat(second.expiresAt()).isAfter(first.expiresAt());
        assertThat(links(team)).isOne();
        joined(student, second.token());
        assertThat(refusal(join(student, first.token()))).isEqualTo(unknown);
    }

    @Test
    void shouldRemoveAnExpiredLinkOnRevokeWithoutRecordingIt() {
        madeLink();
        jdbc.update(
                "UPDATE project_team_join_link SET expires_at = now() - interval '1 minute' WHERE team_id = ?", team);

        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);

        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "revokeJoinLink");
        assertThat(links(team)).isZero();
        assertThat(rows.audit(team)).hasSize(1);
    }

    /** J1. */
    @Test
    void shouldMakeANonMemberAWorkspaceMemberAndATeamMemberInOneJoin() {
        String token = madeLink();
        UUID other = rows.team(workspace, "Mugs");
        long stranger = id(persistAccount("Sam Stranger"));
        Instant before = rows.databaseTime();
        int audited = rows.audit(team).size();

        var joined = joined(stranger, token);

        assertThat(joined.teamId()).isEqualTo(team);
        assertThat(joined.name()).isEqualTo("Cups");
        assertThat(joined.workspace())
                .isEqualTo(new TeamProjectJoinWorkspaceDTO(course.getWorkspaceSlug(), course.getDisplayName()));
        assertThat(joined.joinedAt()).isBetween(before, rows.databaseTime());
        assertThat(joined.disclosures()).containsExactlyElementsOf(NEW_MEMBER_FACTS);
        assertThat(memberships(stranger))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("role", "MEMBER")
                        .containsEntry("role_source", "PERSON")
                        .containsEntry("current", true));
        assertThat(rows.members(team)).containsExactly(stranger);
        assertThat(rows.members(other)).isEmpty();
        assertThat(roleAudit(stranger)).containsExactly("CREATED");
        // The person's own act writes no team audit row: an admin never reads a member's join time.
        assertThat(rows.audit(team)).hasSize(audited);
    }

    /** J2. */
    @Test
    void shouldAddACurrentMemberToTheTeamAndKeepTheirRole() {
        String token = madeLink();
        var membership = memberships(admin);
        var audited = roleAudit(admin);

        var joined = joined(admin, token);

        assertThat(joined.disclosures()).containsExactlyElementsOf(TEAM_FACTS);
        assertThat(rows.members(team)).containsExactly(admin);
        assertThat(memberships(admin)).isEqualTo(membership);
        assertThat(membership)
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("role", "ADMIN").containsEntry("current", true));
        assertThat(roleAudit(admin)).isEqualTo(audited);
    }

    /** J3: a current member and a former non-member join again. */
    @Test
    void shouldAnswerTheSameMembershipWhenJoiningAgainAndWriteNothing() {
        String token = madeLink();
        long stranger = id(persistAccount("Sam Stranger"));
        var firstOfMember = joined(student, token);
        var firstOfStranger = joined(stranger, token);
        int audited = rows.audit(team).size();
        var strangerAudit = roleAudit(stranger);

        var againOfMember = joined(student, token);
        var againOfStranger = joined(stranger, token);

        assertThat(againOfMember).isEqualTo(firstOfMember);
        assertThat(againOfStranger.joinedAt()).isEqualTo(firstOfStranger.joinedAt());
        assertThat(againOfStranger.disclosures()).containsExactlyElementsOf(TEAM_FACTS);
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, stranger);
        assertThat(memberships(stranger)).hasSize(1);
        assertThat(rows.audit(team)).hasSize(audited);
        assertThat(roleAudit(stranger)).isEqualTo(strangerAudit);
    }

    /** J4: earlier team rows stay gone. */
    @Test
    void shouldMakeAPersonWhoLeftAMemberAgainWithoutTheirEarlierTeams() {
        String token = madeLink();
        UUID other = rows.team(workspace, "Mugs", student);
        var first = joined(student, token);
        workspaceMembershipService.leave(workspace, student);
        assertThat(rows.members(team)).isEmpty();

        var again = joined(student, token);

        assertThat(again.joinedAt()).isAfter(first.joinedAt());
        assertThat(again.disclosures()).containsExactlyElementsOf(NEW_MEMBER_FACTS);
        assertThat(memberships(student))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("role", "MEMBER")
                        .containsEntry("role_source", "PERSON")
                        .containsEntry("current", true));
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(rows.members(other)).isEmpty();
    }

    /** J5: as a member and as a non-member. */
    @Test
    void shouldRefuseEveryAccountThatCannotJoinWithTheSameAnswerAndWriteNothing() {
        String token = madeLink();
        String unknownLink = catchThrowableOfType(
                        EntityNotFoundException.class,
                        () -> teamProjects.join(course.getWorkspaceSlug(), student, "A".repeat(43)))
                .getMessage();
        var refused = new ArrayList<Long>();
        var outsiders = new ArrayList<Long>();
        for (boolean isMember : List.of(true, false)) {
            long blocked = account("Bea Blocked", Account.Status.ACTIVE, isMember);
            jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
            long deleting = account("Dee Deleting", Account.Status.ACTIVE, isMember);
            jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", deleting);
            long unclaimed = account("Uma Unclaimed", Account.Status.UNCLAIMED, isMember);
            long erased = account("Eve Erased", Account.Status.ACTIVE, isMember);
            restrictAsErased(erased);
            var these = List.of(blocked, deleting, unclaimed, erased);
            refused.addAll(these);
            if (!isMember) outsiders.addAll(these);
        }

        for (long account : refused) {
            assertThatThrownBy(() -> teamProjects.join(course.getWorkspaceSlug(), account, token))
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage(unknownLink);
        }

        assertThat(rows.members(team)).isEmpty();
        for (long outsider : outsiders) {
            assertThat(memberships(outsider)).isEmpty();
            assertThat(roleAudit(outsider)).isEmpty();
        }
    }

    /** J6: no elevation is needed or recorded. */
    @Test
    void shouldLetAnInstanceAdminWhoIsNoMemberJoinAsAnyPerson() {
        String token = madeLink();
        long operator = id(persistInstanceAdmin("Ines Instance"));

        var joined = Objects.requireNonNull(join(operator, "mock-jwt-admin-", course.getWorkspaceSlug(), token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(joined.disclosures()).containsExactlyElementsOf(NEW_MEMBER_FACTS);
        assertThat(memberships(operator))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("role", "MEMBER")
                        .containsEntry("role_source", "PERSON")
                        .containsEntry("current", true));
        assertThat(rows.members(team)).containsExactly(operator);
        assertThat(roleAudit(operator)).containsExactly("CREATED");
    }

    /** G5a: an admin's removal and a person's own leave. */
    @Test
    void shouldEndEveryTeamOfAPersonWhoIsRemovedOrLeavesAtOnce() {
        long leaver = member(course, "Lee Leaver", WorkspaceRole.MEMBER);
        UUID mugs = rows.team(workspace, "Mugs", student, leaver);
        UUID plates = rows.team(workspace, "Plates", student, leaver);

        client.delete()
                .uri("/workspaces/{slug}/members/{accountId}", course.getWorkspaceSlug(), student)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        workspaceMembershipService.leave(workspace, leaver);

        assertThat(rows.members(mugs)).isEmpty();
        assertThat(rows.members(plates)).isEmpty();
        for (long gone : List.of(student, leaver)) {
            for (UUID teamId : List.of(mugs, plates)) {
                client.get()
                        .uri("/workspaces/{slug}/team-projects/{team}", course.getWorkspaceSlug(), teamId)
                        .headers(headers -> headers.setBearerAuth(token(gone)))
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
            }
        }
    }

    /** G5b: after an own leave the live link admits; after an admin's removal only a newer link does. */
    @Test
    void shouldLetARemovedPersonBackOnlyThroughALiveLink() {
        String token = madeLink();
        long leaver = member(course, "Lee Leaver", WorkspaceRole.MEMBER);
        joined(student, token);
        joined(leaver, token);
        workspaceMembershipService.leave(workspace, leaver);
        client.delete()
                .uri("/workspaces/{slug}/members/{accountId}", course.getWorkspaceSlug(), student)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        joined(leaver, token);
        join(student, token).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(rows.members(team)).containsExactly(leaver);

        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);
        String renewed = madeLink();
        joined(student, renewed);
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, leaver);

        workspaceMembershipService.leave(workspace, leaver);
        link(HttpMethod.DELETE, admin, team).expectStatus().isNoContent().expectBody(Void.class);
        join(leaver, renewed).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(memberships(leaver))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("current", false));
    }

    /** G7a: a provider roster decides membership, so the link admits only current members. */
    @Test
    void shouldRefuseANonMemberWhereMembersComeFromAProviderRoster() {
        connectActivitySource(course, ensureGitHubProvider());
        String token = madeLink();
        long stranger = id(persistAccount("Sam Stranger"));
        var unknown = refusal(join(stranger, course.getWorkspaceSlug(), "A".repeat(43)));
        int audited = rows.audit(team).size();

        assertThat(refusal(preview(stranger, course.getWorkspaceSlug(), token))).isEqualTo(unknown);
        assertThat(refusal(join(stranger, course.getWorkspaceSlug(), token))).isEqualTo(unknown);
        assertThat(memberships(stranger)).isEmpty();
        assertThat(roleAudit(stranger)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);

        assertThat(joined(student, token).disclosures()).containsExactlyElementsOf(TEAM_FACTS);
        assertThat(rows.members(team)).containsExactly(student);
    }

    /** G7: the link says that only current members can join exactly when the join refuses a non-member. */
    @ParameterizedTest
    @ValueSource(strings = {"none", "GitHub organization", "GitLab group", "GitHub user"})
    void shouldSayOnTheLinkExactlyWhenTheJoinRefusesANonMember(String source) {
        switch (source) {
            case "GitHub organization" -> connectActivitySource(course, ensureGitHubProvider());
            case "GitLab group" -> connectActivitySource(course, ensureGitLabProvider());
            case "GitHub user" -> {
                jdbc.update("UPDATE workspace SET account_type = 'USER' WHERE id = ?", workspace);
                connectActivitySource(course, ensureGitHubProvider());
            }
            default -> {}
        }
        madeLink();
        var link = Objects.requireNonNull(link(HttpMethod.GET, admin, team)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody());
        long stranger = id(persistAccount("Sam Stranger"));

        boolean previewAdmits = preview(stranger, course.getWorkspaceSlug(), link.token())
                .returnResult(Void.class)
                .getStatus()
                .is2xxSuccessful();
        boolean joinAdmits = join(stranger, course.getWorkspaceSlug(), link.token())
                .returnResult(Void.class)
                .getStatus()
                .is2xxSuccessful();

        assertThat(link.onlyCurrentMembersCanJoin())
                .isEqualTo(source.endsWith("organization") || source.endsWith("group"));
        assertThat(previewAdmits).isEqualTo(!link.onlyCurrentMembersCanJoin());
        assertThat(joinAdmits).isEqualTo(!link.onlyCurrentMembersCanJoin());
        assertThat(memberships(stranger)).hasSize(joinAdmits ? 1 : 0);
    }

    /** A malformed token is refused as an unknown one is, so the answer says nothing about the slug. */
    @Test
    void shouldRefuseATokenThatIsNoTokenAsAnUnknownOne() {
        madeLink();
        for (String token : List.of("", "A".repeat(42), "A".repeat(44), "A".repeat(42) + "+")) {
            join(student, token).expectStatus().isNotFound().expectBody(Void.class);
            preview(student, course.getWorkspaceSlug(), token)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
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
        return madeLinkDTO().token();
    }

    private TeamProjectJoinLinkDTO madeLinkDTO() {
        return Objects.requireNonNull(link(HttpMethod.POST, admin, team)
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(TeamProjectJoinLinkDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A live link of a new team in {@code in}, made before the case changes that workspace. */
    private String linkIn(Workspace in) {
        long id = Objects.requireNonNull(in.getId());
        return teamProjects.createJoinLink(id, rows.team(id, "Cups")).link().token();
    }

    private long links(UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM project_team_join_link WHERE team_id = ?", Long.class, teamId));
    }

    /** The account's membership rows in this course: none, or one. */
    private List<Map<String, @Nullable Object>> memberships(long account) {
        return jdbc.queryForList(
                "SELECT role, role_source, left_at IS NULL AS current FROM membership"
                        + " WHERE workspace_id = ? AND account_id = ?",
                workspace,
                account);
    }

    /** The actions of the account's role audit rows in this course, oldest first. */
    private List<@Nullable String> roleAudit(long account) {
        return jdbc.queryForList(
                "SELECT action FROM config_audit_event WHERE entity_type = 'WORKSPACE_ROLE'"
                        + " AND workspace_id = ? AND entity_id = ? ORDER BY occurred_at, id",
                String.class,
                workspace,
                String.valueOf(account));
    }

    private TeamProjectJoinDTO joined(long account, String token) {
        return Objects.requireNonNull(join(account, token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private TeamProjectJoinPreviewDTO previewed(long account, String token) {
        return Objects.requireNonNull(preview(account, course.getWorkspaceSlug(), token)
                .expectStatus()
                .isOk()
                .expectBody(TeamProjectJoinPreviewDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec link(HttpMethod method, long account, UUID teamId) {
        return client.method(method)
                .uri(LINK, course.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .exchange();
    }

    private WebTestClient.ResponseSpec preview(long account, String slug, String token) {
        return client.post()
                .uri(JOIN + "/preview", slug)
                .headers(headers -> headers.setBearerAuth(token(account)))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private WebTestClient.ResponseSpec join(long account, String token) {
        return join(account, course.getWorkspaceSlug(), token);
    }

    private WebTestClient.ResponseSpec join(long account, String slug, String token) {
        return join(account, "mock-jwt-member-", slug, token);
    }

    private WebTestClient.ResponseSpec join(long account, String kind, String slug, String token) {
        return client.post()
                .uri(JOIN, slug)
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
        identity.setProviderTeamId("");
        identities.save(identity);
        jdbc.update(
                "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind)"
                        + " VALUES (gen_random_uuid(), ?, ?, '', 'ERASED')",
                provider.getId(),
                "U" + account);
    }

    private long account(String name, Account.Status status, boolean isMember) {
        long account = id(accountRepository.save(AccountFixtures.withStatus(name, status)));
        if (isMember) workspaceMembershipService.createMembership(course, account, WorkspaceRole.MEMBER);
        return account;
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
