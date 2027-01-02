package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

/** Who may set a workspace's own support resources, and what the change records (#4958, rows S1 to S4). */
class SupportResourcesWriteIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEXT = "Ask the team's trusted contact: https://example.org/team";
    private static final String INSTANCE_TEXT = "Talk to the student counselling service: https://example.org/help";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace own;
    private Workspace other;
    private long adminId;

    @BeforeEach
    void twoWorkspacesWithAnAdminInOne() {
        own = workspaces.save(WorkspaceTestFixtures.activeWorkspace("support-own"));
        other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("support-other"));
        adminId = join(own, "ADMIN");
    }

    @Test
    void shouldSaveTheTextInThatWorkspaceOnlyAndAuditItsDigest() {
        assertThat(save(own, token(adminId), TEXT))
                .isEqualTo(new SupportResourcesDTO(TEXT, SupportResourcesDTO.Source.WORKSPACE));

        assertThat(workspaces.findSupportResources(own.getId())).contains(TEXT);
        assertThat(workspaces.findSupportResources(other.getId())).isEmpty();
        Map<String, @Nullable Object> row = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                own.getId(),
                bound -> bound.queryForMap(
                        "SELECT old_value, new_value, elevated_via_instance_admin FROM config_audit_event"
                                + " WHERE entity_type = 'WORKSPACE_SUPPORT_RESOURCES' AND workspace_id = ?",
                        own.getId()));
        assertThat((String) row.get("old_value")).contains("\"set\":false");
        assertThat((String) row.get("new_value")).contains("\"set\":true").doesNotContain("trusted contact");
        assertThat(row.get("elevated_via_instance_admin")).isEqualTo(false);
    }

    @Test
    void shouldLetTheInstanceTextApplyAgainAfterABlankSave() {
        jdbc.update(
                "INSERT INTO operator_statement (organization_id, support_resources) VALUES (current_organization(), ?)",
                INSTANCE_TEXT);
        save(own, token(adminId), TEXT);

        assertThat(save(own, token(adminId), " \n "))
                .isEqualTo(new SupportResourcesDTO(INSTANCE_TEXT, SupportResourcesDTO.Source.INSTANCE));
        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
    }

    @Test
    void shouldFlagAnInstanceAdminWithoutMembershipAsElevated() {
        long instanceAdminId =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());

        grantEmergencyAccess(own, instanceAdminId);
        put(emergencyAddress(own), "mock-jwt-verified-admin-" + instanceAdminId, TEXT)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        var elevated = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                own.getId(),
                bound -> bound.queryForObject(
                        "SELECT elevated_via_instance_admin FROM config_audit_event"
                                + " WHERE entity_type = 'WORKSPACE_SUPPORT_RESOURCES' AND workspace_id = ?",
                        Boolean.class,
                        own.getId()));
        assertThat(elevated).isTrue();
    }

    @Test
    void shouldRefuseAMemberAsForbiddenAndAnOutsiderAsMissing() {
        long memberId = join(own, "MEMBER");
        long otherAdminId = join(other, "ADMIN");

        put(own, token(memberId), TEXT).expectStatus().isForbidden().expectBody(Void.class);
        put(own, token(otherAdminId), TEXT).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
    }

    @Test
    void shouldKeepNoNewTextInASuspendedWorkspace() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", own.getId());

        put(own, token(adminId), TEXT).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
    }

    @Test
    void shouldAnswerAPersonalSpaceAsMissing() {
        long spaceId = PersonalSpaceFixtures.insert(jdbc, adminId);
        String slug = Objects.requireNonNull(
                jdbc.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, spaceId));

        webTestClient
                .put()
                .uri("/workspaces/" + slug + "/support-resources")
                .headers(headers -> headers.setBearerAuth(token(adminId)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body(TEXT))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseATextOverTheLimitAndABodyWithoutTheKey() {
        put(own, token(adminId), "a".repeat(4001))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.text")
                .exists();
        webTestClient
                .put()
                .uri("/workspaces/" + own.getWorkspaceSlug() + "/support-resources")
                .headers(headers -> headers.setBearerAuth(token(adminId)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
    }

    private long join(Workspace workspace, String role) {
        long accountId = Objects.requireNonNull(
                persistAccount(role + " of " + workspace.getWorkspaceSlug()).getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, ?)",
                workspace.getId(),
                accountId,
                role);
        return accountId;
    }

    private static String token(long accountId) {
        return "mock-jwt-member-" + accountId;
    }

    /** A JSON object that keeps a null text, which the application's own mapper would leave out. */
    private static String body(@Nullable String text) {
        return JsonMapper.shared().createObjectNode().put("text", text).toString();
    }

    private SupportResourcesDTO save(Workspace workspace, String token, @Nullable String text) {
        return Objects.requireNonNull(put(workspace, token, text)
                .expectStatus()
                .isOk()
                .expectBody(SupportResourcesDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec put(Workspace workspace, String token, @Nullable String text) {
        return put(workspace.getWorkspaceSlug(), token, text);
    }

    private WebTestClient.ResponseSpec put(String address, String token, @Nullable String text) {
        return webTestClient
                .put()
                .uri("/workspaces/" + address + "/support-resources")
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body(text))
                .exchange();
    }
}
