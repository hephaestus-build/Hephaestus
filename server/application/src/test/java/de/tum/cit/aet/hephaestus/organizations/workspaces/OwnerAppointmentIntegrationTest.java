package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.AdminWorkspaceViewDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.AppointOwnerRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@Tag("integration")
class OwnerAppointmentIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceQueryService workspaceQueryService;

    @Autowired
    private StoredGauges gauges;

    @Autowired
    private MeterRegistry meterRegistry;

    private Workspace workspace;
    private long ownerId;
    private long memberId;
    private long instanceAdminId;

    @BeforeEach
    void setUpWorkspaceWhoseOwnerWasErased() {
        String suffix = Long.toString(System.nanoTime());
        ProviderUser owner = persistUser("erased-owner-" + suffix);
        workspace = createWorkspace("ownerless-" + suffix, "Ownerless", "ownerless", AccountType.ORG, owner);
        ownerId = accountId(owner);
        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", ownerId);
        memberId = join(
                Objects.requireNonNull(persistAccount("Successor " + suffix).getId()), WorkspaceRole.MEMBER);
        instanceAdminId = Objects.requireNonNull(
                persistInstanceAdmin("Instance admin " + suffix).getId());
        grantEmergencyAccess(workspace, instanceAdminId);
    }

    @Test
    void shouldMakeACurrentMemberTheOwnerWhenAnErasureRemovedTheLastOwner() {
        eraseOwnerMembership();
        assertThat(hasOwner()).isFalse();

        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        Map<String, @Nullable Object> membership = jdbc.queryForMap(
                "SELECT role, role_source, left_at FROM membership WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                memberId);
        assertThat(membership.get("role")).isEqualTo("OWNER");
        assertThat(membership.get("role_source")).isEqualTo("PERSON");
        assertThat(membership.get("left_at")).isNull();

        Map<String, @Nullable Object> audit = WorkspaceTestFixtures.readInWorkspace(
                jdbc, workspace.getId(), bound -> bound.queryForMap("""
                SELECT actor_account_id, elevated_via_instance_admin,
                       CAST(old_value AS jsonb) ->> 'role' AS old_role, CAST(new_value AS jsonb) ->> 'role' AS new_role
                  FROM config_audit_event
                 WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ? AND action = 'UPDATED'
                """, workspace.getId(), Long.toString(memberId)));
        assertThat(audit.get("actor_account_id")).isEqualTo(instanceAdminId);
        assertThat(audit.get("elevated_via_instance_admin")).isEqualTo(true);
        assertThat(audit.get("old_role")).isEqualTo("MEMBER");
        assertThat(audit.get("new_role")).isEqualTo("OWNER");
        assertThat(hasOwner()).isTrue();
    }

    @Test
    void shouldMarkTheAuditRowWhenTheInstanceAdminIsAWorkspaceAdmin() {
        eraseOwnerMembership();
        join(instanceAdminId, WorkspaceRole.ADMIN);

        // The emergency address elevates a member too.
        appoint("mock-jwt-verified-admin-" + instanceAdminId, instanceAdminId)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(role(instanceAdminId)).isEqualTo("OWNER");
        Map<String, @Nullable Object> audit = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspace.getId(),
                bound -> bound.queryForMap("""
                SELECT actor_account_id, elevated_via_instance_admin, CAST(old_value AS jsonb) ->> 'role' AS old_role
                  FROM config_audit_event
                 WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ? AND action = 'UPDATED'
                """, workspace.getId(), Long.toString(instanceAdminId)));
        assertThat(audit.get("actor_account_id")).isEqualTo(instanceAdminId);
        assertThat(audit.get("elevated_via_instance_admin")).isEqualTo(true);
        assertThat(audit.get("old_role")).isEqualTo("ADMIN");
    }

    @Test
    void shouldListOnlyCurrentMembersWithAnActiveAccountWhenAskedForActiveMembers() {
        eraseOwnerMembership();
        String suffix = Long.toString(System.nanoTime());
        long left = join(Objects.requireNonNull(persistAccount("Left " + suffix).getId()), WorkspaceRole.MEMBER);
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                left);
        long blocked =
                join(Objects.requireNonNull(persistAccount("Blocked " + suffix).getId()), WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
        long unclaimed = Objects.requireNonNull(
                ensureMembership(workspace, persistUser("unclaimed-" + suffix), WorkspaceRole.MEMBER)
                        .getAccountId());

        List<String> listed = Objects.requireNonNull(webTestClient
                        .get()
                        .uri("/workspaces/{slug}/members?active=true&size=50", emergencyAddress(workspace))
                        .headers(h -> h.setBearerAuth("mock-jwt-verified-admin-" + instanceAdminId))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                        .returnResult()
                        .getResponseBody())
                .content()
                .stream()
                .map(member -> member.account().id())
                .toList();

        assertThat(listed)
                .contains(Long.toString(memberId))
                .doesNotContain(Long.toString(left), Long.toString(blocked), Long.toString(unclaimed));
    }

    @Test
    void shouldRefuseWhenTheWorkspaceHasAnOwner() {
        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("MEMBER");
        assertThat(role(ownerId)).isEqualTo("OWNER");
    }

    @Test
    void shouldRefuseAMemberWhoLeft() {
        eraseOwnerMembership();
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                memberId);

        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("MEMBER");
        assertThat(hasOwner()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"BLOCKED", "DELETING"})
    void shouldRefuseAMemberWhoseAccountIsNotActive(String status) {
        eraseOwnerMembership();
        jdbc.update(
                "DELETING".equals(status)
                        ? "UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?"
                        : "UPDATE account SET status = 'BLOCKED' WHERE id = ?",
                memberId);

        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("MEMBER");
        assertThat(hasOwner()).isFalse();
    }

    @Test
    void shouldRefuseAMemberOfAnotherWorkspaceAndChangeNeitherWorkspace() {
        eraseOwnerMembership();
        String suffix = Long.toString(System.nanoTime());
        ProviderUser otherOwner = persistUser("other-owner-" + suffix);
        Workspace other = createWorkspace("other-" + suffix, "Other", "other-" + suffix, AccountType.ORG, otherOwner);
        long stranger =
                Objects.requireNonNull(persistAccount("Stranger " + suffix).getId());
        workspaceMembershipService.createMembership(other, stranger, WorkspaceRole.MEMBER);

        appoint("mock-jwt-verified-admin-" + instanceAdminId, stranger)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(jdbc.queryForObject(
                        "SELECT role FROM membership WHERE workspace_id = ? AND account_id = ?",
                        String.class,
                        other.getId(),
                        stranger))
                .isEqualTo("MEMBER");
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Long.class,
                        workspace.getId(),
                        stranger))
                .isZero();
        assertThat(hasOwner()).isFalse();
    }

    @Test
    void shouldAppointAnOwnerBesideOneWhoseAccountIsBlocked() {
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", ownerId);
        assertThat(hasOwner()).isFalse();

        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("OWNER");
        assertThat(role(ownerId)).isEqualTo("OWNER");
        assertThat(hasOwner()).isTrue();
    }

    @Test
    void shouldAppointAnOwnerOfAClosedWorkspaceFromItsMembers() {
        eraseOwnerMembership();
        closeWorkspace();

        assertThat(adminView().closingAt()).isNotNull();
        assertThat(memberListStatus("mock-jwt-verified-admin-" + instanceAdminId))
                .isEqualTo(200);
        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("OWNER");
        assertThat(jdbc.queryForMap("SELECT status, closing_at FROM workspace WHERE id = ?", workspace.getId()))
                .containsEntry("status", "SUSPENDED")
                .extractingByKey("closing_at")
                .isNotNull();
        // With an owner, the closed workspace hides its members from an instance admin again.
        assertThat(memberListStatus("mock-jwt-verified-admin-" + instanceAdminId))
                .isEqualTo(404);
    }

    @Test
    void shouldRefuseTheAppointmentInAClosedWorkspaceThatHasAnOwner() {
        closeWorkspace();

        assertThat(memberListStatus("mock-jwt-verified-admin-" + instanceAdminId))
                .isEqualTo(404);
        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("MEMBER");
    }

    @Test
    void shouldKeepAClosedWorkspaceWithoutAnOwnerHiddenFromItsAdmins() {
        eraseOwnerMembership();
        closeWorkspace();
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                memberId);

        assertThat(memberListStatus("mock-jwt-member-" + memberId)).isEqualTo(404);
        appoint("mock-jwt-member-" + memberId, memberId)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("ADMIN");
    }

    @Test
    void shouldTellAnOwnerWhetherNobodyElseWhoCanActOwnsTheWorkspace() {
        assertThat(onlyOwner(ownerId)).isTrue();
        assertThat(onlyOwner(memberId)).isFalse();

        jdbc.update(
                "UPDATE membership SET role = 'OWNER', role_source = 'PERSON' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                memberId);
        assertThat(onlyOwner(ownerId)).isFalse();

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", memberId);
        assertThat(onlyOwner(ownerId)).isTrue();
    }

    @UnboundEntryPoint
    @Test
    void shouldCountTheWorkspaceUntilAnActiveAccountOwnsIt() {
        // A page counts in its organization. Only the gauges start without one.
        workspaceQueryService = fixtureSql.asCaller(workspaceQueryService);
        long before = workspaceQueryService.countWithoutActiveOwner();

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", ownerId);
        assertThat(workspaceQueryService.countWithoutActiveOwner()).isEqualTo(before + 1);
        eraseOwnerMembership();
        assertThat(workspaceQueryService.countWithoutActiveOwner()).isEqualTo(before + 1);

        gauges.sample();
        assertThat(meterRegistry
                        .get(WorkspaceMetrics.WORKSPACE_OWNERLESS)
                        .gauge()
                        .value())
                .isEqualTo(before + 1.0);

        closeWorkspace();
        assertThat(workspaceQueryService.countWithoutActiveOwner()).isEqualTo(before);
    }

    @Test
    void shouldAnswerAsUnknownWhenTheWorkspaceIsSuspended() {
        eraseOwnerMembership();
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace.getId());

        appoint("mock-jwt-verified-admin-" + instanceAdminId, memberId)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(memberListStatus("mock-jwt-verified-admin-" + instanceAdminId))
                .isEqualTo(404);
        assertThat(role(memberId)).isEqualTo("MEMBER");
    }

    @Test
    void shouldRefuseAWorkspaceAdminWhoIsNoInstanceAdmin() {
        eraseOwnerMembership();
        jdbc.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                memberId);

        appoint("mock-jwt-member-" + memberId, memberId)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(role(memberId)).isEqualTo("ADMIN");
        assertThat(hasOwner()).isFalse();
    }

    private long join(long accountId, WorkspaceRole role) {
        return Objects.requireNonNull(workspaceMembershipService
                .createMembership(workspace, accountId, role)
                .getAccountId());
    }

    /** What the person-data erasure of the owner does to their membership. */
    private void eraseOwnerMembership() {
        jdbc.update("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?", workspace.getId(), ownerId);
    }

    private boolean onlyOwner(long accountId) {
        return Objects.requireNonNull(webTestClient
                        .get()
                        .uri("/workspaces")
                        .headers(h -> h.setBearerAuth("mock-jwt-member-" + accountId))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(WorkspaceListItemDTO.class)
                        .returnResult()
                        .getResponseBody())
                .stream()
                .filter(item -> item.id().equals(workspace.getId()))
                .findFirst()
                .orElseThrow()
                .onlyOwner();
    }

    /** What the uninstall of the GitHub App does to the workspace. */
    private void closeWorkspace() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED', closing_at = now() WHERE id = ?", workspace.getId());
    }

    private String addressFor(String token) {
        return token.startsWith("mock-jwt-verified-admin-")
                ? emergencyAddress(workspace)
                : workspace.getWorkspaceSlug();
    }

    private int memberListStatus(String token) {
        return webTestClient
                .get()
                .uri("/workspaces/{slug}/members?active=true", addressFor(token))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value();
    }

    private WebTestClient.ResponseSpec appoint(String token, long accountId) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/members/owner", addressFor(token))
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AppointOwnerRequestDTO(Long.toString(accountId)))
                .exchange();
    }

    private @Nullable String role(long accountId) {
        return jdbc.queryForObject(
                "SELECT role FROM membership WHERE workspace_id = ? AND account_id = ?",
                String.class,
                workspace.getId(),
                accountId);
    }

    private boolean hasOwner() {
        return adminView().hasOwner();
    }

    private AdminWorkspaceViewDTO adminView() {
        return Objects.requireNonNull(webTestClient
                        .get()
                        .uri("/admin/workspaces")
                        .headers(h -> h.setBearerAuth("mock-jwt-organization-admin-" + instanceAdminId))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBodyList(AdminWorkspaceViewDTO.class)
                        .returnResult()
                        .getResponseBody())
                .stream()
                .filter(view -> view.workspaceSlug().equals(workspace.getWorkspaceSlug()))
                .findFirst()
                .orElseThrow();
    }
}
