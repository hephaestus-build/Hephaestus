package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceLlmConnectionControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private InstanceLlmSettingsRepository instanceLlmSettingsRepository;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceLlmConnectionRepository;

    private Workspace setupWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Workspace " + slug, slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private Optional<WorkspaceLlmConnectionDTO> listedConnection(Workspace workspace, Long id) {
        List<WorkspaceLlmConnectionDTO> listed = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceLlmConnectionDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(listed).stream()
                .filter(c -> c.id().equals(id))
                .findFirst();
    }

    private WorkspaceLlmConnectionDTO createConnection(Workspace workspace, String slug) {
        var request = new CreateWorkspaceLlmConnectionRequestDTO(
                slug,
                "My Provider",
                LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                LlmApiProtocol.OPENAI_COMPLETIONS,
                LlmAuthMode.BEARER,
                "sk-workspace-secret-9999",
                true,
                LlmConnectionPlatform.AZURE);
        return Objects.requireNonNull(webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceLlmConnectionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    @WithAdminUser
    void shouldSayThatTheProviderRefusesTheKeyUntilAnAdminEntersANewOne() {
        Workspace workspace = setupWorkspace("byo-key-refused");
        WorkspaceLlmConnectionDTO connection = createConnection(workspace, "key-refused");
        Instant since = Instant.parse("2026-12-20T08:15:00Z");
        WorkspaceLlmConnection stored =
                workspaceLlmConnectionRepository.findById(connection.id()).orElseThrow();
        stored.setKeyRefusedAt(since);
        workspaceLlmConnectionRepository.save(stored);
        assertThat(listedConnection(workspace, connection.id()))
                .hasValueSatisfying(listed -> assertThat(listed.keyRefusedAt()).isEqualTo(since));

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/connections/{id}", workspace.getWorkspaceSlug(), connection.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmConnectionRequestDTO(null, "sk-new-key-7890", null, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(listedConnection(workspace, connection.id()))
                .hasValueSatisfying(listed -> assertThat(listed.keyRefusedAt()).isNull());
    }

    @Test
    @WithAdminUser
    void workspaceAdminCanCreateListUpdateAndDeleteAConnection() {
        Workspace workspace = setupWorkspace("byo-crud-ws");
        WorkspaceLlmConnectionDTO created = createConnection(workspace, "my-openai");

        assertThat(created).isNotNull();
        assertThat(created.hasApiKey()).isTrue();
        assertThat(created.apiKeyLast4()).isEqualTo("9999");
        assertThat(created.connectionPlatform()).isEqualTo(LlmConnectionPlatform.AZURE);
        assertThat(created.purposes()).containsExactly(ModelPurpose.PRACTICE_REVIEW, ModelPurpose.CONVERSATION);

        assertThat(listedConnection(workspace, created.id())).hasValueSatisfying(listed -> {
            assertThat(listed.slug()).isEqualTo("my-openai");
            assertThat(listed.apiProtocol()).isEqualTo(LlmApiProtocol.OPENAI_COMPLETIONS);
        });

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1);

        var updateRequest = new UpdateWorkspaceLlmConnectionRequestDTO("Renamed", null, null, null, null, true);
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/connections/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("Renamed")
                .jsonPath("$.connectionPlatform")
                .doesNotExist();

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/llm/connections/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(listedConnection(workspace, created.id())).isEmpty();
    }

    @Test
    @WithAdminUser
    void apiKeyIsNeverExposedInAnyResponse() {
        Workspace workspace = setupWorkspace("byo-redaction-ws");

        String body = webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceLlmConnectionRequestDTO(
                        "redact-me",
                        "Redact Me",
                        LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        LlmAuthMode.BEARER,
                        "sk-super-secret-workspace-value",
                        true,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).isNotNull();
        assertThat(body).doesNotContain("sk-super-secret-workspace-value");
        assertThat(body).doesNotContain("\"apiKey\"");
        assertThat(body).contains("hasApiKey");
    }

    @Test
    @WithMentorUser
    void aWorkspaceMemberCannotReachTheEndpoint() {
        Workspace workspace = setupWorkspace("byo-member-ws");
        // Login must match @WithMentorUser's default "mentor" principal so the workspace membership
        // resolver finds this exact row.
        User mentor = persistUser("mentor");
        ensureMembership(workspace, mentor, WorkspaceRole.MEMBER);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void aConnectionIdFromAnotherWorkspaceIsNotFoundThroughYourOwnSlug() {
        Workspace workspaceA = setupWorkspace("byo-tenancy-a");
        WorkspaceLlmConnectionDTO connectionInA = createConnection(workspaceA, "conn-in-a");

        User ownerB = persistUser("byo-tenancy-owner-b");
        Workspace workspaceB =
                createWorkspace("byo-tenancy-b", "Tenancy B", "byo-tenancy-org-b", AccountType.ORG, ownerB);
        ensureAdminMembership(workspaceB);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/llm/connections/{id}", workspaceB.getWorkspaceSlug(), connectionInA.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(listedConnection(workspaceA, connectionInA.id())).isPresent();
    }

    @Test
    @WithMentorUser
    void shouldNotFindAnotherWorkspaceButStillAdmitTheAdminOfTheirOwn() {
        // A genuine (non-superadmin) workspace ADMIN — app_admin JWT authority is a separate,
        // instance-wide elevation (see WithAdminUser's javadoc); this proves the ordinary
        // membership-scoped path independent of that bypass.
        User admin = persistUser("mentor");
        Workspace workspace =
                createWorkspace("byo-realadmin-ws", "Real Admin", "byo-realadmin-org", AccountType.ORG, admin);
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);

        Workspace otherWorkspace = createWorkspace(
                "byo-nonmember-ws-2",
                "Non Member 2",
                "byo-nonmember-org-2",
                AccountType.ORG,
                persistUser("byo-nonmember-owner-2"));

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/connections", otherWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void creatingAConnectionIsForbiddenWhenTheInstanceHasDisabledWorkspaceByoConnections() {
        Workspace workspace = setupWorkspace("byo-gate-ws");
        InstanceLlmSettings settings = new InstanceLlmSettings();
        settings.setId((short) 1);
        settings.setAllowWorkspaceConnections(false);
        instanceLlmSettingsRepository.save(settings);

        var request = new CreateWorkspaceLlmConnectionRequestDTO(
                "gated-out",
                "Gated Out",
                LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                LlmApiProtocol.OPENAI_COMPLETIONS,
                LlmAuthMode.BEARER,
                null,
                true,
                null);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldCreateTheConnectionWhenItsProtocolIsNativeMessages() {
        Workspace workspace = setupWorkspace("byo-native-messages");

        webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "displayName", "Messages",
                        "baseUrl", LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                        "apiProtocol", "anthropic-messages"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.apiProtocol")
                .isEqualTo("anthropic-messages");
    }

    @Test
    @WithAdminUser
    void shouldRejectTheConnectionWhenItsProtocolIsNotOneHephaestusSpeaks() {
        Workspace workspace = setupWorkspace("byo-protocol-ws");

        webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "displayName", "Unknown protocol",
                        "baseUrl", LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                        "apiProtocol", "unsupported-protocol"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }
}
