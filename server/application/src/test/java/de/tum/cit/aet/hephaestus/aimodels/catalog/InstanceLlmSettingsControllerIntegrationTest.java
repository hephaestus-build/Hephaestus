package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@ResourceLock(LlmCatalogTestFixtures.INSTANCE_SETTINGS)
@ResourceLock(LlmCatalogTestFixtures.PERSONAL_PURSE)
class InstanceLlmSettingsControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        settings.deleteAll();
        persistUser("admin");
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private InstanceLlmSettingsRepository settings;

    @AfterEach
    void leaveTheDefaults() {
        InstanceLlmSettings defaults = new InstanceLlmSettings();
        defaults.setId((short) 1);
        settings.save(defaults);
    }

    @Test
    void getReturnsDefaultsBeforeAnyUpdate() {
        InstanceLlmSettingsDTO settings = webTestClient
                .get()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(InstanceLlmSettingsDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(settings).isNotNull();
        assertThat(settings.allowWorkspaceConnections()).isTrue();
    }

    @Test
    void appAdminCanUpdateSettingsAndGetReflectsThePatch() {
        var request = new UpdateInstanceLlmSettingsRequestDTO("api.openai.com\napi.anthropic.com", false);

        InstanceLlmSettingsDTO updated = webTestClient
                .put()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(InstanceLlmSettingsDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(updated).isNotNull();
        assertThat(updated.allowWorkspaceConnections()).isFalse();
        assertThat(updated.allowedEgressHosts()).contains("api.openai.com");

        InstanceLlmSettingsDTO fetched = webTestClient
                .get()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(InstanceLlmSettingsDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(fetched).isNotNull();
        assertThat(fetched.allowWorkspaceConnections()).isFalse();
    }

    @Test
    void anAbsentFieldOnPatchLeavesItsCurrentValueUntouched() {
        webTestClient
                .put()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateInstanceLlmSettingsRequestDTO("api.openai.com", false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        InstanceLlmSettingsDTO fetched = webTestClient
                .put()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateInstanceLlmSettingsRequestDTO("api.openai.com\napi.anthropic.com", null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(InstanceLlmSettingsDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(fetched).isNotNull();
        assertThat(fetched.allowWorkspaceConnections()).isFalse();
        assertThat(fetched.allowedEgressHosts()).contains("api.anthropic.com");
    }

    @Test
    void nonAdminIsForbidden() {
        webTestClient
                .get()
                .uri("/admin/llm/settings")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
