package de.tum.cit.aet.hephaestus.workspaces.instance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivitySettingsController.PublicActivityPolicyDTO;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The switch of the public activity pages: the revision of a change, and its audit event. */
class PublicActivityPolicyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String URI = "/admin/settings/public-activity";
    private static final String OPERATOR_URI = "/admin/settings/operator";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private long adminId;

    @BeforeEach
    void anInstanceAdmin() {
        adminId = Objects.requireNonNull(
                persistInstanceAdmin("Public activity admin").getId());
    }

    @Test
    void shouldRequireTheCurrentRevisionFromTheFirstSaveOn() {
        assertThat(jdbc.queryForList("SELECT version FROM public_activity_policy WHERE id = 1", Long.class))
                .as("nobody has chosen yet")
                .isEmpty();
        PublicActivityPolicyDTO initial = get();
        PublicActivityPolicyDTO saved = save(initial.etag(), "{\"allowed\":true}");

        put(null, "{\"allowed\":false}").expectStatus().isEqualTo(428).expectBody(Void.class);
        put(initial.etag(), "{\"allowed\":false}").expectStatus().isEqualTo(412).expectBody(Void.class);

        assertThat(saved.allowed()).isTrue();
        assertThat(get()).isEqualTo(saved);
        assertThat(events()).containsExactly("{\"allowed\":true}");
    }

    @Test
    void shouldSaveOneOfTwoFirstChoicesThatArriveTogether() throws Exception {
        long otherAdminId = Objects.requireNonNull(
                persistInstanceAdmin("Second public activity admin").getId());
        String etag = get().etag();

        List<Future<Integer>> saves;
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            // Both requests reach the table before either can write to it.
            saves = Objects.requireNonNull(transactions.execute(_ -> {
                jdbc.execute("LOCK TABLE public_activity_policy IN EXCLUSIVE MODE");
                var started = List.of(
                        requests.submit(() -> status(put(adminId, etag, "{\"allowed\":true}"))),
                        requests.submit(() -> status(put(otherAdminId, etag, "{\"allowed\":false}"))));
                await().atMost(Duration.ofSeconds(4))
                        .until(() -> Objects.equals(
                                jdbc.queryForObject(
                                        "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                                + " AND datname = current_database()"
                                                + " AND query LIKE '%INTO public_activity_policy%'",
                                        Long.class),
                                2L));
                return started;
            }));
        }

        assertThat(List.of(saves.get(0).get(), saves.get(1).get())).containsExactlyInAnyOrder(200, 412);
        assertThat(get().allowed()).isEqualTo(saves.get(0).get() == 200);
    }

    @Test
    void shouldKeepTheRevisionWhenAnotherSettingChanges() {
        String etag = save(get().etag(), "{\"allowed\":true}").etag();
        String statement = Objects.requireNonNull(webTestClient
                .get()
                .uri(OPERATOR_URI)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class)
                .returnResult()
                .getResponseHeaders()
                .getETag());

        webTestClient
                .put()
                .uri(OPERATOR_URI)
                .headers(headers -> {
                    headers.setBearerAuth("mock-jwt-admin-" + adminId);
                    headers.set(HttpHeaders.IF_MATCH, statement);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"name": "Example University", "statementUrl": null, "notEmployer": false, "supportResources": null}
                        """)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(save(etag, "{\"allowed\":false}").allowed()).isFalse();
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

    private static int status(WebTestClient.ResponseSpec response) {
        return response.expectBody(Void.class).returnResult().getStatus().value();
    }

    private WebTestClient.ResponseSpec put(@Nullable String etag, String body) {
        return put(adminId, etag, body);
    }

    private WebTestClient.ResponseSpec put(long accountId, @Nullable String etag, String body) {
        return webTestClient
                .put()
                .uri(URI)
                .headers(headers -> {
                    headers.setBearerAuth("mock-jwt-admin-" + accountId);
                    if (etag != null) {
                        headers.set(HttpHeaders.IF_MATCH, etag);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
