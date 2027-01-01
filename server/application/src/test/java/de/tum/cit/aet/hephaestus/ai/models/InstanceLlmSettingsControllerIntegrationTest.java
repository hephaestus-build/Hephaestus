package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.ai.privacy.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class InstanceLlmSettingsControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AgentPersonDataCatalog privacy;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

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

    /** An erasure selects its rows first. Another admin can save the settings before the step that clears them. */
    @Test
    void shouldKeepTheAdminWhoSavedTheSettingsWhileAnotherAdminIsErased() {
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
        long erased = Objects.requireNonNull(
                accounts.save(new Account("Erased admin")).getId());
        long other =
                Objects.requireNonNull(accounts.save(new Account("Other admin")).getId());
        var store = privacy.contributors().stream()
                .filter(candidate -> candidate.store().equals("instance_llm_settings"))
                .map(StillMatchingErasure.class::cast)
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(erased, List.of(), List.of());
        jdbc.update("UPDATE instance_llm_settings SET updated_by_account_id = ?", erased);
        var selection = ((PersonDataContributor) store).select(scope);
        assertThat(selection.rows()).hasSize(1);
        jdbc.update("UPDATE instance_llm_settings SET updated_by_account_id = ?", other);

        assertThat(store.reapplyOnRetry())
                .as("a request then erases with the check")
                .isTrue();
        assertThat(store.eraseStillMatching(selection, scope)).isZero();
        assertThat(updatedBy()).isEqualTo(other);

        jdbc.update("UPDATE instance_llm_settings SET updated_by_account_id = ?", erased);
        assertThat(store.eraseStillMatching(selection, scope)).isOne();
        assertThat(updatedBy()).isNull();
    }

    private @Nullable Long updatedBy() {
        return jdbc.queryForObject("SELECT updated_by_account_id FROM instance_llm_settings", Long.class);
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
