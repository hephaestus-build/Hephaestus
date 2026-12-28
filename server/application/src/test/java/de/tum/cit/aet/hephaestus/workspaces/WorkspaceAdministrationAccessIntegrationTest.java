package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntryViewDTO;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@WithMentorUser
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class WorkspaceAdministrationAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace memberWorkspace;
    private Workspace adminWorkspace;
    private Workspace otherWorkspace;

    @BeforeEach
    void setUpWorkspaces() {
        var reader = persistUser("mentor");
        var owner = persistUser("configuration-owner");
        memberWorkspace = createWorkspace("config-member", "Member", "config-member", AccountType.ORG, owner);
        adminWorkspace = createWorkspace("config-admin", "Admin", "config-admin", AccountType.ORG, owner);
        otherWorkspace = createWorkspace("config-other", "Other", "config-other", AccountType.ORG, owner);
        ensureMembership(memberWorkspace, reader, WorkspaceRole.MEMBER);
        ensureMembership(adminWorkspace, reader, WorkspaceRole.ADMIN);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/connections/catalog",
                "/connections/1",
                "/connections/1/sync",
                "/connections/1/sync/resources",
                "/connections/1/sync/jobs",
                "/connections/1/provider-resource-cleanup",
                "/connections/outline/api-key",
                "/failed-events",
                "/repositories",
                "/repositories/stopped",
                "/repositories/selection",
                "/slack/scopes",
                "/slack/channels",
                "/slack/channels/candidates",
                "/slack/channels/C12345678/consent-events",
                "/outline/collections",
                "/outline/collections/candidates",
                "/llm/usage?month=2026-01",
                "/llm/settings",
                "/llm/connections",
                "/llm/models",
                "/llm/available-models",
                "/model-assignments",
                "/notices",
                "/onboarding/settings",
                "/onboarding/settings/links",
                "/passkey-policy",
                "/mcp-grants",
                "/public-activity",
                "/config-audit",
                "/config-audit/count",
                "/config-audit/1"
            })
    void privateReadsRefuseMembersAndHideAnUnrelatedWorkspace(String path) {
        call(HttpMethod.GET, memberWorkspace, path).exchange().expectStatus().isForbidden();
        call(HttpMethod.GET, otherWorkspace, path).exchange().expectStatus().isNotFound();
    }

    @Test
    void replayRefusesMembersAndHidesAnUnrelatedWorkspace() {
        call(HttpMethod.POST, memberWorkspace, "/failed-events/1/replays")
                .exchange()
                .expectStatus()
                .isForbidden();
        call(HttpMethod.POST, otherWorkspace, "/failed-events/1/replays")
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void lifecycleAndNameWritesRefuseMembers() {
        call(HttpMethod.PATCH, memberWorkspace, "/name")
                .bodyValue(Map.of("displayName", "Changed"))
                .exchange()
                .expectStatus()
                .isForbidden();
        call(HttpMethod.PATCH, otherWorkspace, "/name")
                .bodyValue(Map.of("displayName", "Changed"))
                .exchange()
                .expectStatus()
                .isNotFound();
        call(HttpMethod.PATCH, memberWorkspace, "/status")
                .bodyValue(Map.of("status", "SUSPENDED"))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void renamedWorkspaceKeepsItsSlugAndItsAuditEntryCannotBeReadFromAnotherWorkspace() {
        call(HttpMethod.PATCH, adminWorkspace, "/name")
                .bodyValue(Map.of("displayName", "  New name  "))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("New name")
                .jsonPath("$.workspaceSlug")
                .isEqualTo("config-admin");

        call(HttpMethod.GET, adminWorkspace, "/config-audit?entityType=WORKSPACE_FEATURES&changedKey=displayName")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1);

        Long id = jdbc.queryForObject(
                "SELECT id FROM config_audit_event WHERE workspace_id = ? AND 'displayName' = ANY(changed_keys)",
                Long.class,
                adminWorkspace.getId());
        call(HttpMethod.GET, adminWorkspace, "/config-audit/" + id)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConfigAuditEntryViewDTO.class);
        ensureMembership(otherWorkspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        call(HttpMethod.GET, otherWorkspace, "/config-audit/" + id)
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    private WebTestClient.RequestBodySpec call(HttpMethod method, Workspace workspace, String path) {
        return client.method(method)
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                .headers(TestAuthUtils.withCurrentUser());
    }
}
