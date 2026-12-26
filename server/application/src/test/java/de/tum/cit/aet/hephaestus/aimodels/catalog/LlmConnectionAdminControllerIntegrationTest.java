package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@ResourceLock(value = LlmCatalogTestFixtures.INSTANCE_SETTINGS, mode = ResourceAccessMode.READ)
class LlmConnectionAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmModelRepository llmModelRepository;

    @Autowired
    private LlmConnectionRepository llmConnectionRepository;

    @OwnMock
    private LlmModelCapabilityProbe capabilityProbe;

    private List<LlmConnectionDTO> listedConnections() {
        List<LlmConnectionDTO> listed = webTestClient
                .get()
                .uri("/admin/llm/connections")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(LlmConnectionDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(listed);
    }

    private Optional<LlmConnectionDTO> listedConnection(Long id) {
        return listedConnections().stream().filter(c -> c.id().equals(id)).reduce((first, second) -> {
            throw new AssertionError("The list names one connection twice");
        });
    }

    private LlmConnectionDTO createConnection(String slug) {
        var request = new CreateLlmConnectionRequestDTO(
                slug,
                "Test Connection",
                LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                LlmApiProtocol.OPENAI_COMPLETIONS,
                LlmAuthMode.BEARER,
                "sk-test-secret-1234",
                true,
                LlmConnectionPlatform.AZURE);
        return Objects.requireNonNull(webTestClient
                .post()
                .uri("/admin/llm/connections")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(LlmConnectionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private LlmModel testedModel(Long connectionId, String slug) {
        LlmConnection connection =
                llmConnectionRepository.findById(connectionId).orElseThrow();
        LlmModel model = LlmCatalogTestFixtures.model(connection, slug, slug + "-upstream");
        model.setForcedToolChoice(true);
        return llmModelRepository.save(model);
    }

    private void update(Long connectionId, UpdateLlmConnectionRequestDTO request) {
        webTestClient
                .patch()
                .uri("/admin/llm/connections/{id}", connectionId)
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private @Nullable Boolean forcedToolChoice(LlmModel model) {
        return llmModelRepository.findById(model.getId()).orElseThrow().getForcedToolChoice();
    }

    @Test
    void shouldKeepTheEarlierResultWhenTheTestAfterAKeyChangeDoesNotFinish() {
        LlmConnectionDTO connection = createConnection(Unique.slug("key-timeout"));
        LlmModel model = testedModel(connection.id(), "key-timeout-model");
        when(capabilityProbe.probe(
                        argThat(ref -> ref != null && model.getId().equals(ref.modelId())), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.TIMEOUT));

        update(connection.id(), new UpdateLlmConnectionRequestDTO(null, "sk-timeout-key-3456", null, null, null, null));

        // The save commits before the re-test starts, so once the probe ran, any change by the save would show.
        verify(capabilityProbe, timeout(10_000))
                .probe(argThat(ref -> ref != null && model.getId().equals(ref.modelId())), any(), anyString());
        assertThat(forcedToolChoice(model)).isTrue();
    }

    @Test
    void shouldTestTheConnectionsModelsAgainWithTheNewKeyAfterItsKeyChanges() {
        LlmConnectionDTO connection = createConnection(Unique.slug("key-retested"));
        LlmModel model = testedModel(connection.id(), "key-retested-model");
        // Only a test sent with the new key answers; one sent before the key committed would carry the old key.
        when(capabilityProbe.probe(
                        argThat(ref -> ref != null && model.getId().equals(ref.modelId())),
                        argThat(target -> target != null && "sk-retest-key-9012".equals(target.apiKey())),
                        anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.finished(false));

        update(connection.id(), new UpdateLlmConnectionRequestDTO(null, "sk-retest-key-9012", null, null, null, null));

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(forcedToolChoice(model)).isFalse());
    }

    @Test
    void shouldSayThatTheProviderRefusesTheKeyUntilAnAdminEntersANewOne() {
        LlmConnectionDTO connection = createConnection(Unique.slug("key-refused"));
        Instant since = Instant.parse("2026-12-20T08:15:00Z");
        LlmConnection stored = llmConnectionRepository.findById(connection.id()).orElseThrow();
        stored.setKeyRefusedAt(since);
        llmConnectionRepository.save(stored);
        assertThat(listedConnection(connection.id()))
                .hasValueSatisfying(listed -> assertThat(listed.keyRefusedAt()).isEqualTo(since));

        update(connection.id(), new UpdateLlmConnectionRequestDTO("Renamed", null, null, null, null, null));
        assertThat(listedConnection(connection.id()))
                .hasValueSatisfying(listed -> assertThat(listed.keyRefusedAt()).isEqualTo(since));

        update(connection.id(), new UpdateLlmConnectionRequestDTO(null, "sk-new-key-7890", null, null, null, null));
        assertThat(listedConnection(connection.id()))
                .hasValueSatisfying(listed -> assertThat(listed.keyRefusedAt()).isNull());
    }

    @Test
    void appAdminCanCreateListUpdateAndDeleteAConnection() {
        String slug = Unique.slug("openai-prod");
        LlmConnectionDTO created = createConnection(slug);
        assertThat(created).isNotNull();
        assertThat(created.slug()).isEqualTo(slug);
        assertThat(created.hasApiKey()).isTrue();
        assertThat(created.apiKeyLast4()).isEqualTo("1234");
        assertThat(created.connectionPlatform()).isEqualTo(LlmConnectionPlatform.AZURE);
        assertThat(created.purposes()).containsExactly(ModelPurpose.PRACTICE_REVIEW, ModelPurpose.CONVERSATION);

        assertThat(listedConnections()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(created.id());
            assertThat(row.slug()).isEqualTo(slug);
        });

        var updateRequest = new UpdateLlmConnectionRequestDTO("Renamed Connection", null, null, null, null, true);
        webTestClient
                .patch()
                .uri("/admin/llm/connections/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("Renamed Connection")
                // The key was never re-supplied on this update — it must survive untouched.
                .jsonPath("$.hasApiKey")
                .isEqualTo(true)
                .jsonPath("$.apiKeyLast4")
                .isEqualTo("1234")
                .jsonPath("$.connectionPlatform")
                .doesNotExist();

        webTestClient
                .delete()
                .uri("/admin/llm/connections/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(listedConnections()).isEmpty();
    }

    @Test
    void apiKeyIsNeverExposedInAnyResponse() {
        String body = webTestClient
                .post()
                .uri("/admin/llm/connections")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateLlmConnectionRequestDTO(
                        Unique.slug("redaction-test"),
                        "Redaction Test",
                        LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        LlmAuthMode.BEARER,
                        "sk-super-secret-value",
                        true,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).isNotNull();
        assertThat(body).doesNotContain("sk-super-secret-value");
        assertThat(body).doesNotContain("\"apiKey\"");
        assertThat(body).contains("hasApiKey");
    }

    @Test
    void deletingAConnectionWithModelsReturns409() {
        LlmConnectionDTO connection = createConnection(Unique.slug("in-use-connection"));
        llmModelRepository.save(LlmCatalogTestFixtures.model(
                llmConnectionRepository.findById(connection.id()).orElseThrow(), "gpt-5-eu", "gpt-5"));

        webTestClient
                .delete()
                .uri("/admin/llm/connections/{id}", connection.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
    }

    @Test
    void nonAdminIsForbidden() {
        webTestClient
                .get()
                .uri("/admin/llm/connections")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
