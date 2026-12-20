package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinLinkDTO;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An admin's removal from the workspace or from a team refuses the person's way back through every team project join
 * link that existed at the removal; a newer link admits them. A person's own leave refuses nothing. The methods name
 * the rows B1 to B8 of the case table in LF-BUILD-1; B6 (a removal beside a join) is in
 * {@link TeamProjectLockIntegrationTest}.
 */
class TeamJoinBlockIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String WORKSPACE_WIDE = "workspace";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private TransactionTemplate transactions;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long admin;
    private long student;
    private UUID team;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        course = course("block");
        workspace = Objects.requireNonNull(course.getId());
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
        student = member(course, "Stu Student", WorkspaceRole.MEMBER);
        team = rows.team(workspace, "Cups");
    }

    /** B1. */
    @Test
    void shouldRefuseAPersonAnAdminRemovedThroughALinkMadeBefore() {
        String token = link(course, admin, team);
        rows.team(workspace, "Mugs", student);
        removeFromWorkspace(course, student);
        int audited = rows.audit(team).size();
        var roleAudited = roleAudit(workspace, student);

        refused(preview(student, course, token));
        refused(join(student, course, token));

        assertThat(blocks(workspace, student)).containsExactly(WORKSPACE_WIDE);
        assertThat(membership(workspace, student)).containsEntry("current", false);
        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.audit(team)).hasSize(audited);
        assertThat(roleAudit(workspace, student)).isEqualTo(roleAudited);
    }

    /** B2. */
    @Test
    void shouldAdmitAPersonAnAdminRemovedThroughALinkMadeAfter() {
        link(course, admin, team);
        removeFromWorkspace(course, student);

        String renewed = renewLink(course, admin, team);

        admitted(preview(student, course, renewed));
        admitted(join(student, course, renewed));
        assertThat(membership(workspace, student))
                .containsEntry("role", "MEMBER")
                .containsEntry("role_source", "PERSON")
                .containsEntry("current", true);
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(roleAudit(workspace, student)).endsWith("CREATED");
    }

    /** B3. */
    @Test
    void shouldRefuseAPersonAnAdminRemovedFromTheTeamThroughItsOldLink() {
        String token = link(course, admin, team);
        addToTeam(course, team, student);
        removeFromTeam(course, team, student);
        var before = membership(workspace, student);

        refused(preview(student, course, token));
        refused(join(student, course, token));

        assertThat(blocks(workspace, student)).containsExactly(team.toString());
        assertThat(membership(workspace, student)).isEqualTo(before).containsEntry("current", true);
        assertThat(rows.members(team)).isEmpty();
    }

    /**
     * An erasure marks the account before it clears the stores, so a removal while the erasure runs writes no block
     * that would outlive it. An unknown account gets none either.
     */
    @Test
    void shouldWriteNoBlockForAnAccountWhoseErasureBeganOrThatDoesNotExist() {
        addToTeam(course, team, student);
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", student);

        removeFromTeam(course, team, student);
        removeFromWorkspace(course, student);
        removeFromTeam(course, team, 987_654_321L);
        // Taking out an account that is in no team changes nothing, so it writes no audit row.
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "removeMember");

        assertThat(blocks(workspace, student)).isEmpty();
        assertThat(blocks(workspace, 987_654_321L)).isEmpty();
        assertThat(rows.members(team)).isEmpty();
    }

    /** A removed team takes no join, so its blocks go with it; a block of another team stays. */
    @Test
    void shouldDeleteTheBlocksOfATeamWithItsRemoval() {
        UUID kept = rows.team(workspace, "Mugs");
        addToTeam(course, team, student);
        removeFromTeam(course, team, student);
        addToTeam(course, kept, student);
        removeFromTeam(course, kept, student);

        client.delete()
                .uri("/workspaces/{slug}/admin/team-projects/{team}", course.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(bearer(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(blocks(workspace, student)).containsExactly(kept.toString());
    }

    /** B4. */
    @Test
    void shouldAdmitAPersonAnAdminRemovedFromTheTeamThroughANewLink() {
        link(course, admin, team);
        addToTeam(course, team, student);
        removeFromTeam(course, team, student);

        String renewed = renewLink(course, admin, team);

        admitted(join(student, course, renewed));
        assertThat(rows.members(team)).containsExactly(student);
    }

    /** B5: a person's own leave of the workspace or of the team blocks nothing. */
    @Test
    void shouldAdmitAPersonWhoLeftByOwnActThroughTheOldLink() {
        String token = link(course, admin, team);
        long leaver = member(course, "Lee Leaver", WorkspaceRole.MEMBER);
        admitted(join(student, course, token));
        admitted(join(leaver, course, token));

        client.delete()
                .uri("/workspaces/{slug}/team-projects/{team}/members/me", course.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(bearer(student)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        workspaceMembershipService.leave(workspace, leaver);
        assertThat(rows.members(team)).isEmpty();

        admitted(join(student, course, token));
        admitted(join(leaver, course, token));
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, leaver);
        assertThat(blocks(workspace, student)).isEmpty();
        assertThat(blocks(workspace, leaver)).isEmpty();
    }

    /** B7: the person's erasure takes their blocks, and a purge takes the workspace's. */
    @Test
    void shouldDeleteTheBlocksWithThePersonsErasureAndWithAPurge() {
        long other = member(course, "Oli Other", WorkspaceRole.MEMBER);
        removeFromWorkspace(course, student);
        removeFromWorkspace(course, other);
        Workspace neighbour = course("neighbour");
        long neighbourId = Objects.requireNonNull(neighbour.getId());
        long neighbourAdmin = member(neighbour, "Nia Admin", WorkspaceRole.ADMIN);
        workspaceMembershipService.createMembership(neighbour, other, WorkspaceRole.MEMBER);
        removeFromWorkspace(neighbour, other, neighbourAdmin);
        PersonDataContributor store = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals("team_join_block"))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(student, List.of(), List.of());

        Long erased = transactions.execute(status -> store.erase(store.select(person), person));

        assertThat(erased).isEqualTo(1L);
        assertThat(blocks(workspace, student)).isEmpty();
        assertThat(blocks(workspace, other)).containsExactly(WORKSPACE_WIDE);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(blocks(workspace, other)).isEmpty();
        assertThat(blocks(neighbourId, other)).containsExactly(WORKSPACE_WIDE);
    }

    /** B8. */
    @Test
    void shouldRefuseNoLinkOfAnotherTeamOrOfAnotherWorkspace() {
        UUID mugs = rows.team(workspace, "Mugs");
        String ofCups = link(course, admin, team);
        String ofMugs = link(course, admin, mugs);
        addToTeam(course, team, student);
        removeFromTeam(course, team, student);
        Workspace neighbour = course("neighbour");
        long neighbourAdmin = member(neighbour, "Nia Admin", WorkspaceRole.ADMIN);
        UUID theirs = rows.team(Objects.requireNonNull(neighbour.getId()), "Cups");
        String ofTheirs = link(neighbour, neighbourAdmin, theirs);
        long mover = member(course, "Max Mover", WorkspaceRole.MEMBER);
        workspaceMembershipService.createMembership(neighbour, mover, WorkspaceRole.MEMBER);
        removeFromWorkspace(course, mover);

        refused(join(student, course, ofCups));
        admitted(join(student, course, ofMugs));
        refused(join(mover, course, ofMugs));
        admitted(join(mover, neighbour, ofTheirs));

        assertThat(rows.members(mugs)).containsExactly(student);
        assertThat(rows.members(theirs)).containsExactly(mover);
    }

    private String link(Workspace in, long staff, UUID teamId) {
        return Objects.requireNonNull(client.post()
                        .uri("/workspaces/{slug}/admin/team-projects/{team}/join-link", in.getWorkspaceSlug(), teamId)
                        .headers(headers -> headers.setBearerAuth(bearer(staff)))
                        .exchange()
                        .expectStatus()
                        .is2xxSuccessful()
                        .expectBody(TeamProjectJoinLinkDTO.class)
                        .returnResult()
                        .getResponseBody())
                .token();
    }

    /** The admin's way to let a removed person back: revoke the old link and make a new one. */
    private String renewLink(Workspace in, long staff, UUID teamId) {
        client.method(HttpMethod.DELETE)
                .uri("/workspaces/{slug}/admin/team-projects/{team}/join-link", in.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth(bearer(staff)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        return link(in, staff, teamId);
    }

    private void removeFromWorkspace(Workspace in, long account) {
        removeFromWorkspace(in, account, admin);
    }

    private void removeFromWorkspace(Workspace in, long account, long staff) {
        client.delete()
                .uri("/workspaces/{slug}/members/{accountId}", in.getWorkspaceSlug(), account)
                .headers(headers -> headers.setBearerAuth(bearer(staff)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private void addToTeam(Workspace in, UUID teamId, long account) {
        teamMember(HttpMethod.PUT, in, teamId, account);
    }

    private void removeFromTeam(Workspace in, UUID teamId, long account) {
        teamMember(HttpMethod.DELETE, in, teamId, account);
    }

    private void teamMember(HttpMethod method, Workspace in, UUID teamId, long account) {
        client.method(method)
                .uri(
                        "/workspaces/{slug}/admin/team-projects/{team}/members/{account}",
                        in.getWorkspaceSlug(),
                        teamId,
                        account)
                .headers(headers -> headers.setBearerAuth(bearer(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec preview(long account, Workspace in, String token) {
        return client.post()
                .uri("/team-project-joins/{slug}/preview", in.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(bearer(account)))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private WebTestClient.ResponseSpec join(long account, Workspace in, String token) {
        return client.post()
                .uri("/team-project-joins/{slug}", in.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(bearer(account)))
                .bodyValue(Map.of("token", token))
                .exchange();
    }

    private static void admitted(WebTestClient.ResponseSpec response) {
        response.expectStatus().isOk().expectBody(Void.class);
    }

    private static void refused(WebTestClient.ResponseSpec response) {
        response.expectStatus().isNotFound().expectBody(Void.class);
    }

    /** The account's blocks in the workspace: a team's id, or {@value #WORKSPACE_WIDE} for a workspace removal. */
    private List<@Nullable String> blocks(long workspaceId, long account) {
        return jdbc.queryForList(
                "SELECT coalesce(team_id::text, ?) FROM team_join_block WHERE workspace_id = ? AND account_id = ?"
                        + " ORDER BY blocked_at",
                String.class,
                WORKSPACE_WIDE,
                workspaceId,
                account);
    }

    private Map<String, @Nullable Object> membership(long workspaceId, long account) {
        return jdbc.queryForMap(
                "SELECT role, role_source, left_at IS NULL AS current FROM membership"
                        + " WHERE workspace_id = ? AND account_id = ?",
                workspaceId,
                account);
    }

    private List<@Nullable String> roleAudit(long workspaceId, long account) {
        return jdbc.queryForList(
                "SELECT action FROM config_audit_event WHERE entity_type = 'WORKSPACE_ROLE'"
                        + " AND workspace_id = ? AND entity_id = ? ORDER BY occurred_at, id",
                String.class,
                workspaceId,
                String.valueOf(account));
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

    private static String bearer(long account) {
        return "mock-jwt-member-" + account;
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }
}
