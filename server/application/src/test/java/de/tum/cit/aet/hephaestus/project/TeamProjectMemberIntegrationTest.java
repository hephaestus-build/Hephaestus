package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Instant;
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

class TeamProjectMemberIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-projects/{team}/members/{account}";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityRepository identities;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long admin;
    private long student;
    private UUID team;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        Workspace unsaved = WorkspaceTestFixtures.activeWorkspace(
                "members-" + UUID.randomUUID().toString().substring(0, 8));
        unsaved.setPublicActivityEnabled(false);
        course = workspaces.save(unsaved);
        workspace = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspace, true);
        admin = member("Ada Admin", WorkspaceRole.ADMIN);
        student = member("Stu Student", WorkspaceRole.MEMBER);
        team = rows.team(workspace, "Cups");
    }

    @Test
    void shouldAddACurrentMemberWithAnActiveAccountAndRecordTheCountOnly() {
        long hidden = member("Hal Hidden", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE membership SET hidden = TRUE WHERE workspace_id = ? AND account_id = ?", workspace, hidden);
        Instant before = rows.databaseTime();

        add(team, student).expectStatus().isNoContent().expectBody(Void.class);
        add(team, hidden).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, hidden);
        assertThat(rows.joinedAt(team, student)).isBetween(before, rows.databaseTime());
        assertThat(rows.audit(team))
                .extracting(row -> row.get("action"), row -> row.get("old_value"), row -> row.get("new_value"))
                .containsExactly(
                        tuple(
                                "UPDATED",
                                "{\"name\":\"Cups\",\"memberCount\":0}",
                                "{\"name\":\"Cups\",\"memberCount\":1}"),
                        tuple(
                                "UPDATED",
                                "{\"name\":\"Cups\",\"memberCount\":1}",
                                "{\"name\":\"Cups\",\"memberCount\":2}"));
    }

    @Test
    void shouldChangeNothingWhenAMemberIsAddedAgain() {
        add(team, student).expectStatus().isNoContent().expectBody(Void.class);
        Instant joined = rows.joinedAt(team, student);

        add(team, student).expectStatus().isNoContent().expectBody(Void.class);

        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "addMember");
        assertThat(rows.joinedAt(team, student)).isEqualTo(joined);
        assertThat(rows.audit(team)).hasSize(1);
    }

    @Test
    void shouldRefuseEveryPersonWhoCannotJoinWithOneAnswer() {
        long left = member("Lee Left", WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace, left);
        long stranger = id(persistAccount("Sam Stranger"));
        long suspended = member("Sue Suspended", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'SUSPENDED' WHERE id = ?", suspended);
        long deleting = member("Dee Deleting", WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", deleting);
        long unclaimed =
                id(accountRepository.save(AccountFixtures.withStatus("Uma Unclaimed", Account.Status.UNCLAIMED)));
        workspaceMembershipService.createMembership(course, unclaimed, WorkspaceRole.MEMBER);
        long erased = member("Eve Erased", WorkspaceRole.MEMBER);
        restrictAsErased(erased);

        var refusals = List.of(left, stranger, 987_654_321L, suspended, deleting, unclaimed, erased).stream()
                .map(account -> refusal(add(team, account)))
                .toList();

        assertThat(refusals).containsOnly(refusals.getFirst());
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).isEmpty();
    }

    @Test
    void shouldFindNoRemovedOrUnknownTeamToJoinOrLeave() {
        UUID removed = rows.team(workspace, "Plates", student);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);

        for (UUID missing : List.of(removed, UUID.randomUUID())) {
            add(missing, student).expectStatus().isNotFound().expectBody(Void.class);
            remove(missing, student).expectStatus().isNotFound().expectBody(Void.class);
        }

        assertThat(rows.members(removed)).containsExactly(student);
        assertThat(rows.audit(removed)).isEmpty();
    }

    @Test
    void shouldWithdrawWhatARemovedMemberSubmittedToThatTeamOnly() {
        long classmate = member("Cleo Classmate", WorkspaceRole.MEMBER);
        UUID cups = rows.team(workspace, "Bottles", student, classmate);
        UUID mugs = rows.team(workspace, "Mugs", student);
        long board = rows.item(workspace, cups);
        long other = rows.item(workspace, mugs);
        rows.version(workspace, board, 1, student, "30 days");
        rows.version(workspace, board, 2, classmate, "30 days");
        rows.version(workspace, board, 3, student, "30 days");
        rows.version(workspace, other, 1, student, "30 days");

        remove(cups, student).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.members(cups)).containsExactly(classmate);
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN", "AVAILABLE", "WITHDRAWN");
        assertThat(rows.versionStates(workspace, other)).containsExactly("AVAILABLE");
        assertThat(rows.audit(cups))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("action", "UPDATED")
                        .containsEntry("old_value", "{\"name\":\"Bottles\",\"memberCount\":2}")
                        .containsEntry("new_value", "{\"name\":\"Bottles\",\"memberCount\":1}"));
        assertThat(rows.memberRemovalFacts(workspace, cups, student)).isOne();
    }

    @Test
    void shouldChangeNothingWhenThePersonIsNotInTheTeam() {
        remove(team, student).expectStatus().isNoContent().expectBody(Void.class);
        remove(team, 987_654_321L).expectStatus().isNoContent().expectBody(Void.class);

        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "removeMember");
        assertThat(rows.audit(team)).isEmpty();
        assertThat(rows.memberRemovalFacts(workspace, team, student)).isZero();
    }

    @Test
    void shouldBeginANewMembershipAfterARejoinAndRestoreNothing() {
        add(team, student).expectStatus().isNoContent().expectBody(Void.class);
        Instant first = rows.joinedAt(team, student);
        long board = rows.item(workspace, team);
        rows.version(workspace, board, 1, student, "30 days");
        remove(team, student).expectStatus().isNoContent().expectBody(Void.class);

        add(team, student).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.joinedAt(team, student)).isAfter(first);
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldRemoveAMemberWhoseAccountWasBlockedAfterTheJoin() {
        add(team, student).expectStatus().isNoContent().expectBody(Void.class);
        jdbc.update("UPDATE account SET status = 'SUSPENDED' WHERE id = ?", student);

        remove(team, student).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows.members(team)).isEmpty();
    }

    private long member(String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(course, account, role);
        return account;
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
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

    private WebTestClient.ResponseSpec add(UUID teamId, long account) {
        return send(HttpMethod.PUT, teamId, account);
    }

    private WebTestClient.ResponseSpec remove(UUID teamId, long account) {
        return send(HttpMethod.DELETE, teamId, account);
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, UUID teamId, long account) {
        return client.method(method)
                .uri(ROUTE, course.getWorkspaceSlug(), teamId, account)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange();
    }
}
