package de.tum.cit.aet.hephaestus.actions.silentmode;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.actions.silentmode.EmergencyStopAdminController.EmergencyStopDTO;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStopQuery;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class EmergencyStopAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String URI = "/admin/settings/emergency-stop";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private EmergencyStopQuery query;

    @Autowired
    private JdbcTemplate jdbc;

    private long adminId;
    private String admin = "";

    @BeforeEach
    void neverStopped() {
        adminId = Objects.requireNonNull(
                persistInstanceAdmin("Emergency stop admin").getId());
        admin = "mock-jwt-admin-" + adminId;
        SilentModeRows.turnOff(jdbc);
        EmergencyStops.forget(jdbc);
    }

    @AfterEach
    void release() {
        EmergencyStops.forget(jdbc);
    }

    @Test
    void shouldRefuseEveryoneButAnInstanceAdmin() {
        String member = "mock-jwt-member-" + persistAccount("Plain member").getId();

        read(null).expectStatus().isUnauthorized().expectBody(Void.class);
        read(member).expectStatus().isForbidden().expectBody(Void.class);
        change(member, true, null).expectStatus().isForbidden().expectBody(Void.class);

        assertThat(query.isStopped()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStopAndReleaseWithoutAChangeOfSilentMode(boolean silent) {
        SilentModeRows.set(jdbc, silent);
        assertThat(query.endedUntil()).isEmpty();

        var on = body(change(admin, true, null));
        assertThat(on.stopped()).isTrue();
        assertThat(on.stoppedAt()).isNotNull();
        assertThat(query.isStopped()).isTrue();
        assertThat(SilentModeRows.isOn(jdbc)).isEqualTo(silent);
        assertThat(body(change(admin, true, null)))
                .as("a stop that is on keeps its start")
                .isEqualTo(on);

        var off = body(change(admin, false, on.etag()));
        assertThat(off.stopped()).isFalse();
        assertThat(query.isStopped()).isFalse();
        assertThat(query.endedUntil())
                .hasValueSatisfying(until -> assertThat(until).isAfterOrEqualTo(on.stoppedAt()));
        assertThat(SilentModeRows.isOn(jdbc)).isEqualTo(silent);
        assertThat(jdbc.queryForList(
                        "SELECT CAST(details AS jsonb) ->> 'stopped' FROM auth_event"
                                + " WHERE event_type = 'EMERGENCY_STOP_CHANGED' AND result = 'SUCCESS'"
                                + " AND acting_account_id = ? ORDER BY id",
                        String.class,
                        adminId))
                .as("one record for each change")
                .containsExactly("true", "false");
    }

    @Test
    void shouldReleaseOnlyWithTheExactCurrentTag() {
        String before = body(read(admin)).etag();
        var on = body(change(admin, true, null));

        change(admin, false, null).expectStatus().isEqualTo(428).expectBody(Void.class);
        change(admin, false, before).expectStatus().isEqualTo(412).expectBody(Void.class);
        assertThat(query.isStopped()).isTrue();

        assertThat(body(change(admin, false, on.etag())).stopped()).isFalse();
    }

    @Test
    void shouldAskForARecentSignInOnlyToRelease() {
        String stale = "mock-jwt-stale-admin-" + adminId;

        var on = body(change(stale, true, null));
        change(stale, false, on.etag())
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(query.isStopped()).isTrue();
    }

    @Test
    void shouldStopWithoutARowAndKeepSilentModeOn() {
        SilentModeRows.remove(jdbc);
        assertThat(body(read(admin)).stopped()).isFalse();

        assertThat(body(change(admin, true, null)).stopped()).isTrue();

        assertThat(SilentModeRows.isOn(jdbc)).isTrue();
    }

    @Test
    void shouldRefuseABodyWithoutTheState() {
        var on = body(change(admin, true, null));

        send(admin, Map.of(), on.etag()).expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(query.isStopped()).isTrue();
    }

    private static EmergencyStopDTO body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(EmergencyStopDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec read(@Nullable String token) {
        return webTestClient
                .get()
                .uri(URI)
                .headers(headers -> {
                    if (token != null) headers.setBearerAuth(token);
                })
                .exchange();
    }

    private WebTestClient.ResponseSpec change(String token, boolean stopped, @Nullable String etag) {
        return send(token, Map.of("stopped", stopped), etag);
    }

    private WebTestClient.ResponseSpec send(String token, Map<String, ?> body, @Nullable String etag) {
        return webTestClient
                .patch()
                .uri(URI)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (etag != null) headers.set(HttpHeaders.IF_MATCH, etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
