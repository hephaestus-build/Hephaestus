package de.tum.cit.aet.hephaestus.operations.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.operations.settings.PublicActivitySettingsController.PublicActivityPolicyDTO;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The switch of the public activity pages: its default, its revision and its audit event. */
class PublicActivityPolicyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String URI = "/admin/settings/public-activity";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    private long adminId;

    @BeforeEach
    void anInstanceAdmin() {
        adminId = Objects.requireNonNull(
                persistInstanceAdmin("Public activity admin").getId());
    }

    @Test
    void shouldFollowTheConfiguredDefaultAgainAfterTheChoiceIsRemoved() {
        PublicActivityPolicyDTO initial = get();
        assertThat(initial).isEqualTo(new PublicActivityPolicyDTO(false, false, true, "\"0\""));

        PublicActivityPolicyDTO chosen = save(initial.etag(), "{\"allowed\":true}");
        assertThat(chosen).isEqualTo(new PublicActivityPolicyDTO(true, false, false, chosen.etag()));

        PublicActivityPolicyDTO removed = save(chosen.etag(), "{\"allowed\":null}");
        assertThat(removed).isEqualTo(new PublicActivityPolicyDTO(false, false, true, removed.etag()));
        assertThat(get()).isEqualTo(removed);
        assertThat(events())
                .containsExactly(
                        "{\"allowed\":true,\"usesDefault\":false}", "{\"allowed\":false,\"usesDefault\":true}");
    }

    @Test
    void shouldRequireTheCurrentRevision() {
        PublicActivityPolicyDTO initial = get();
        PublicActivityPolicyDTO saved = save(initial.etag(), "{\"allowed\":true}");

        put(null, "{\"allowed\":false}").expectStatus().isEqualTo(428).expectBody(Void.class);
        put(initial.etag(), "{\"allowed\":false}").expectStatus().isEqualTo(412).expectBody(Void.class);

        assertThat(get()).isEqualTo(saved);
        assertThat(events()).hasSize(1);
    }

    @Test
    void shouldRefuseABodyWithoutTheKey() {
        PublicActivityPolicyDTO saved = save(get().etag(), "{\"allowed\":true}");

        put(saved.etag(), "{}").expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(get()).isEqualTo(saved);
    }

    @Test
    void shouldRecordNothingForAnUnchangedChoice() {
        PublicActivityPolicyDTO saved = save(get().etag(), "{\"allowed\":true}");

        assertThat(save(saved.etag(), "{\"allowed\":true}")).isEqualTo(saved);
        AuditedRequestCheck.acceptUnchanged(PublicActivitySettingsController.class, "update");

        assertThat(events()).hasSize(1);
    }

    @Test
    void shouldKeepTheOldChoiceWhenItsAuditEventCannotBeStored() {
        String etag = get().etag();
        jdbc.execute("ALTER TABLE auth_event ADD CONSTRAINT refuse_public_activity"
                + " CHECK (event_type <> 'PUBLIC_ACTIVITY_CHANGED') NOT VALID");
        try {
            put(etag, "{\"allowed\":true}")
                    .expectStatus()
                    .value(status -> assertThat(status).isGreaterThanOrEqualTo(400))
                    .expectBody(Void.class);
        } finally {
            jdbc.execute("ALTER TABLE auth_event DROP CONSTRAINT refuse_public_activity");
        }

        assertThat(get().usesDefault()).isTrue();
    }

    private List<@Nullable String> events() {
        return jdbc.queryForList(
                "SELECT details FROM auth_event WHERE event_type = 'PUBLIC_ACTIVITY_CHANGED'"
                        + " AND acting_account_id = ? AND result = 'SUCCESS' ORDER BY id",
                String.class,
                adminId);
    }

    private PublicActivityPolicyDTO get() {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PublicActivityPolicyDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private PublicActivityPolicyDTO save(String etag, String body) {
        return Objects.requireNonNull(put(etag, body)
                .expectStatus()
                .isOk()
                .expectBody(PublicActivityPolicyDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec put(@Nullable String etag, String body) {
        return webTestClient
                .put()
                .uri(URI)
                .headers(headers -> {
                    headers.setBearerAuth("mock-jwt-admin-" + adminId);
                    if (etag != null) {
                        headers.set(HttpHeaders.IF_MATCH, etag);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
