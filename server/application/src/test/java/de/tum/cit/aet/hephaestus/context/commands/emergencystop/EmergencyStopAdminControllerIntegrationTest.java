package de.tum.cit.aet.hephaestus.context.commands.emergencystop;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.emergencystop.EmergencyStopAdminController.EmergencyStopDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class EmergencyStopAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private EmergencyStop stop;

    @Autowired
    private SilentModeQuery silentMode;

    @Autowired
    private OutboundEgressGuard egress;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    private long adminId;
    private String admin = "";

    @BeforeEach
    void signInAnAdmin() {
        adminId = Objects.requireNonNull(
                persistInstanceAdmin("Emergency stop admin").getId());
        // The organization owns silent mode, and the installation owns the emergency stop.
        fixtureRows.update("UPDATE account SET organization_admin = TRUE WHERE id = ?", adminId);
        admin = "mock-jwt-admin-" + adminId;
        fixtureRows.update("DELETE FROM emergency_stop WHERE id = 1");
        SilentModeRows.turnOff(fixtureSql);
    }

    @Test
    void shouldRefuseEveryoneButAnInstanceAdmin() {
        String member = "mock-jwt-member-" + persistAccount("Plain member").getId();

        send(HttpMethod.GET, null, null).expectStatus().isUnauthorized().expectBody(Void.class);
        for (var method : List.of(HttpMethod.GET, HttpMethod.PUT, HttpMethod.DELETE)) {
            send(method, member, null).expectStatus().isForbidden().expectBody(Void.class);
        }

        assertThat(stop.isOn()).isFalse();
    }

    @Test
    void shouldStopTheWorkAndLeaveSilentModeOnAfterTheRelease() {
        assertThat(egress.deliveryAllowed("test")).isTrue();
        String beforeTheStop = silentTag();

        var on = body(send(HttpMethod.PUT, admin, null));

        assertThat(on.engaged()).isTrue();
        assertThat(on.stoppedAt()).isNotNull();
        assertThat(stop.isOn()).isTrue();
        assertThat(silentMode.isSilentModeEngaged()).isTrue();
        assertThat(egress.deliveryAllowed("test")).isFalse();
        turnSilentModeOff(silentTag()).expectStatus().isEqualTo(409).expectBody(Void.class);

        var off = body(send(HttpMethod.DELETE, admin, on.etag()));

        assertThat(off.engaged()).isFalse();
        assertThat(off.stoppedAt()).as("work from before the stop still ends").isEqualTo(on.stoppedAt());
        assertThat(egress.deliveryAllowed("test")).as("silent mode is still on").isFalse();
        turnSilentModeOff(beforeTheStop).expectStatus().isEqualTo(412).expectBody(Void.class);
        turnSilentModeOff(silentTag()).expectStatus().isOk().expectBody(Void.class);
        assertThat(egress.deliveryAllowed("test")).isTrue();
        assertThat(fixtureRows.queryForList(
                        "SELECT event_type || ' ' || (CAST(details AS jsonb) ->> 'engaged') FROM auth_event"
                                + " WHERE event_type IN ('EMERGENCY_STOP_CHANGED', 'SILENT_MODE_CHANGED')"
                                + " AND acting_account_id = ? ORDER BY id",
                        String.class,
                        adminId))
                .containsExactly(
                        "SILENT_MODE_CHANGED true",
                        "EMERGENCY_STOP_CHANGED true",
                        "EMERGENCY_STOP_CHANGED false",
                        "SILENT_MODE_CHANGED false");
    }

    @Test
    void shouldKeepTheReasonOfSilentModeThatWasOnBeforeTheStop() {
        fixtureRows.update("UPDATE silent_mode SET engaged = TRUE, reason = 'Earlier incident'");
        String beforeTheStop = silentTag();

        var on = body(send(HttpMethod.PUT, admin, null));
        body(send(HttpMethod.DELETE, admin, on.etag()));

        assertThat(fixtureRows.queryForObject("SELECT reason FROM silent_mode", String.class))
                .isEqualTo("Earlier incident");
        turnSilentModeOff(beforeTheStop).expectStatus().isEqualTo(412).expectBody(Void.class);
        assertThat(silentMode.isSilentModeEngaged()).isTrue();
    }

    @Test
    void shouldAskForARecentSignInOnlyForTheRelease() {
        String stale = "mock-jwt-stale-admin-" + adminId;

        var on = body(send(HttpMethod.PUT, stale, null));
        send(HttpMethod.DELETE, stale, on.etag())
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(stop.isOn()).isTrue();
    }

    @Test
    void shouldReleaseOnlyTheStopThatTheAdminSaw() {
        send(HttpMethod.DELETE, admin, "\"none\"").expectStatus().isEqualTo(412).expectBody(Void.class);
        var first = body(send(HttpMethod.PUT, admin, null));
        var second = body(send(HttpMethod.PUT, admin, null));

        send(HttpMethod.DELETE, admin, null).expectStatus().isEqualTo(428).expectBody(Void.class);
        send(HttpMethod.DELETE, admin, first.etag())
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        assertThat(stop.isOn()).isTrue();

        assertThat(body(send(HttpMethod.DELETE, admin, second.etag())).engaged())
                .isFalse();
    }

    /**
     * Work that starts at the same time: the stop waits for it, so its time is later than that start. The database
     * gives both times, so the clock of a server does not change their order.
     */
    @Test
    void shouldWaitForWorkThatStartsAndRefuseTheWorkAfterIt() throws Exception {
        body(send(
                HttpMethod.DELETE,
                admin,
                body(send(HttpMethod.PUT, admin, null)).etag()));
        var startedAt = new AtomicReference<Instant>();
        var starting = HeldTransaction.holdIn(
                transactions, jdbc, () -> startedAt.set(stop.holdOff().orElseThrow()));

        var on = CompletableFuture.supplyAsync(() -> body(send(HttpMethod.PUT, admin, null)));
        starting.commitAfter(on);

        assertThat(on.get().engaged()).isTrue();
        var stoppedAt = Objects.requireNonNull(on.get().stoppedAt());
        assertThat(stoppedAt).isAfterOrEqualTo(startedAt.get());
        assertThat(transactions.<Optional<Instant>>execute(_ -> stop.holdOff())).isEmpty();
        body(send(HttpMethod.DELETE, admin, on.get().etag()));
        assertThat(transactions.<Optional<Instant>>execute(_ -> stop.holdOff()))
                .as("work after the release")
                .hasValueSatisfying(at -> assertThat(at).isAfter(stoppedAt));
    }

    /** Only the shared lock shows the stop that is not committed yet: silent mode itself is still off then. */
    @Test
    void shouldRefuseToTurnSilentModeOffWhileAStopCommits() throws Exception {
        body(send(
                HttpMethod.DELETE,
                admin,
                body(send(HttpMethod.PUT, admin, null)).etag()));
        String tag = silentTag();
        var stopping = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.update("UPDATE emergency_stop SET engaged = TRUE, stopped_at = now() WHERE id = 1"));

        var off = CompletableFuture.supplyAsync(() -> turnSilentModeOff(tag)
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value());
        stopping.commitAfter(off);

        assertThat(off.get()).isEqualTo(409);
        assertThat(silentMode.isSilentModeEngaged()).isTrue();
    }

    private static EmergencyStopDTO body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(EmergencyStopDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private String silentTag() {
        return "\"" + fixtureRows.queryForObject("SELECT revision FROM silent_mode", String.class) + "\"";
    }

    private WebTestClient.ResponseSpec turnSilentModeOff(String etag) {
        return webTestClient
                .patch()
                .uri("/admin/settings/silent-mode")
                .headers(headers -> {
                    headers.setBearerAuth("mock-jwt-organization-admin-" + adminId);
                    headers.set(HttpHeaders.IF_MATCH, etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"engaged\":false}")
                .exchange();
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, @Nullable String token, @Nullable String etag) {
        return webTestClient
                .method(method)
                .uri("/admin/settings/emergency-stop")
                .headers(headers -> {
                    if (token != null) headers.setBearerAuth(token);
                    if (etag != null) headers.set(HttpHeaders.IF_MATCH, etag);
                })
                .exchange();
    }
}
