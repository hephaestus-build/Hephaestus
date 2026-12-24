package de.tum.cit.aet.hephaestus.operations.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.operations.settings.PublicActivitySettingsController.PublicActivityPolicyDTO;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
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

/** The switch of the public activity pages: the revision of a change, and its audit event. */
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
    void shouldRequireTheCurrentRevision() {
        PublicActivityPolicyDTO initial = get();
        PublicActivityPolicyDTO saved = save(initial.etag(), "{\"allowed\":true}");

        put(null, "{\"allowed\":false}").expectStatus().isEqualTo(428).expectBody(Void.class);
        put(initial.etag(), "{\"allowed\":false}").expectStatus().isEqualTo(412).expectBody(Void.class);

        assertThat(saved.allowed()).isTrue();
        assertThat(get()).isEqualTo(saved);
        assertThat(events()).containsExactly("{\"allowed\":true}");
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
        JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION refuse_public_activity_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type = 'PUBLIC_ACTIVITY_CHANGED'
                    THEN RAISE EXCEPTION 'test refuses the public activity audit'; END IF;
                    RETURN NEW;
                END $$
                """);
        owner.execute("CREATE TRIGGER refuse_public_activity_audit BEFORE INSERT ON auth_event"
                + " FOR EACH ROW EXECUTE FUNCTION refuse_public_activity_audit()");
        try {
            put(etag, "{\"allowed\":true}").expectStatus().is5xxServerError().expectBody(Void.class);
        } finally {
            owner.execute("DROP TRIGGER refuse_public_activity_audit ON auth_event");
            owner.execute("DROP FUNCTION refuse_public_activity_audit()");
        }

        assertThat(get().allowed()).isFalse();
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
