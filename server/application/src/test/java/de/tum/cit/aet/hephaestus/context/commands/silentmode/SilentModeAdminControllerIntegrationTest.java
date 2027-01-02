package de.tum.cit.aet.hephaestus.context.commands.silentmode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.signin.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeAdminController.SilentModeDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class SilentModeAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String URI = "/admin/settings/silent-mode";
    private static final String OPERATOR_URI = "/admin/settings/operator";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private SilentModeQuery silentModeQuery;

    @Autowired
    private SilentModeService silentMode;

    @Autowired
    private AuthEventRepository authEvents;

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
    void turnOffSilentMode() {
        adminId = Objects.requireNonNull(
                persistOrganizationAdmin("Silent mode admin").getId());
        admin = "mock-jwt-organization-admin-" + adminId;
        SilentModeRows.turnOff(fixtureSql);
    }

    @Test
    void shouldRefuseEveryoneButAnOrganizationAdmin() {
        String member = "mock-jwt-member-" + persistAccount("Plain member").getId();
        String instanceAdmin =
                "mock-jwt-admin-" + persistInstanceAdmin("Instance admin").getId();

        read(null).expectStatus().isUnauthorized().expectBody(Void.class);
        for (String caller : new String[] {member, instanceAdmin}) {
            read(caller).expectStatus().isForbidden().expectBody(Void.class);
            change(caller, true, null, null).expectStatus().isForbidden().expectBody(Void.class);
        }

        assertThat(silentModeQuery.isSilentModeEngaged()).isFalse();
    }

    @Test
    void shouldTurnSilentModeOnAndOffAndRecordTheChange() {
        assertThat(state().engaged()).isFalse();

        SilentModeDTO on = body(change(admin, true, "  incident #42  ", null));

        assertThat(on.engaged()).isTrue();
        assertThat(on.reason()).isEqualTo("incident #42");
        assertThat(on.changedAt()).isNotNull();
        assertThat(on.changedByAccountId()).isEqualTo(adminId);
        assertThat(fixtureRows.queryForList(
                        "SELECT result, CAST(details AS jsonb) ->> 'reason' AS reason FROM auth_event"
                                + " WHERE event_type = 'SILENT_MODE_CHANGED' AND acting_account_id = ?",
                        adminId))
                .containsExactly(Map.of("result", "SUCCESS", "reason", "incident #42"));
        assertThat(state()).isEqualTo(on);
        // The port that each delivery path asks sees it too.
        assertThat(silentModeQuery.isSilentModeEngaged()).isTrue();

        SilentModeDTO off = body(change(admin, false, "ignored", on.etag()));

        assertThat(off.engaged()).isFalse();
        assertThat(off.reason()).isNull();
        assertThat(silentModeQuery.isSilentModeEngaged()).isFalse();
    }

    /** The outbox ends what was queued before silent mode went off, so a second change to off must not move that time. */
    @Test
    void shouldKeepTheTimeWhenSilentModeIsOffAlready() {
        SilentModeDTO on = body(change(admin, true, null, null));
        SilentModeDTO off = body(change(admin, false, null, on.etag()));

        SilentModeDTO again = body(change(admin, false, null, off.etag()));

        assertThat(off.changedAt()).isNotNull().isNotEqualTo(on.changedAt());
        assertThat(again.changedAt()).isEqualTo(off.changedAt());
    }

    @Test
    void shouldStoreNoReasonWhenItIsMissingOrBlank() {
        assertThat(body(change(admin, true, null, null)).reason()).isNull();
        assertThat(body(change(admin, true, "   ", null)).reason()).isNull();
    }

    @Test
    void shouldAskForARecentSignInOnlyToTurnSilentModeOff() {
        String stale = "mock-jwt-stale-organization-admin-" + adminId;

        SilentModeDTO on = body(change(stale, true, null, null));
        change(stale, false, null, on.etag())
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(silentModeQuery.isSilentModeEngaged()).isTrue();
        assertThat(authEvents.findByAccountSince(adminId, Instant.now().minus(Duration.ofMinutes(5))))
                .filteredOn(event -> event.getResult() == AuthEvent.Result.FAILURE)
                .singleElement()
                .extracting(AuthEvent::getEventType)
                .isEqualTo(AuthEvent.EventType.SILENT_MODE_CHANGED);
    }

    @Test
    void shouldTurnOffOnlyWithTheExactCurrentTag() {
        String before = state().etag();
        SilentModeDTO on = body(change(admin, true, null, null));
        SilentModeDTO again = body(change(admin, true, null, null));

        change(admin, false, null, null).expectStatus().isEqualTo(428).expectBody(Void.class);
        for (String refused : new String[] {before, on.etag(), "W/" + again.etag(), "*", "\"none\""}) {
            change(admin, false, null, refused).expectStatus().isEqualTo(412).expectBody(Void.class);
        }
        assertThat(state()).isEqualTo(again);

        assertThat(body(change(admin, false, null, again.etag())).engaged()).isFalse();
    }

    @Test
    void shouldTurnOffAfterAnotherInstanceSettingChanged() {
        SilentModeDTO on = body(change(admin, true, null, null));
        String statement = Objects.requireNonNull(webTestClient
                .get()
                .uri(OPERATOR_URI)
                .headers(headers -> headers.setBearerAuth(admin))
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
                .headers(headers -> headers.setBearerAuth(admin))
                .header(HttpHeaders.IF_MATCH, statement)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("""
                        {"name":"Example University","statementUrl":null,"supportResources":null}
                        """)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(body(change(admin, false, null, on.etag())).engaged()).isFalse();
    }

    @Test
    void shouldBeOnWithoutARowAndTurnOffWithTheTagOfTheMissingRow() {
        SilentModeRows.remove(fixtureSql);

        SilentModeDTO missing = state();
        assertThat(missing).isEqualTo(new SilentModeDTO(true, "\"none\"", null, null, null));
        assertThat(silentModeQuery.isSilentModeEngaged()).isTrue();
        assertThat(SilentModeRows.exists(fixtureSql)).as("a read stores no row").isFalse();
        change(admin, false, null, null).expectStatus().isEqualTo(428).expectBody(Void.class);

        assertThat(body(change(admin, false, null, missing.etag())).engaged()).isFalse();

        change(admin, false, null, missing.etag()).expectStatus().isEqualTo(412).expectBody(Void.class);
    }

    @Test
    void shouldTurnOnWithoutARow() {
        SilentModeRows.remove(fixtureSql);

        assertThat(body(change(admin, true, "First change", null)).reason()).isEqualTo("First change");
    }

    /** The change to off has read the state before the other admin's change to on commits. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStayOnWhenAnotherAdminTurnsItOnAtTheSameTime(boolean rowExists) throws Exception {
        if (!rowExists) SilentModeRows.remove(fixtureSql);
        String read = state().etag();
        var other = HeldTransaction.holdIn(transactions, jdbc, () -> silentMode.turnOn("Incident", adminId));

        var off = CompletableFuture.supplyAsync(() -> change(admin, false, null, read)
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value());
        other.commitAfter(off);

        assertThat(off.get()).isEqualTo(412);
        assertThat(state().engaged()).isTrue();
        assertThat(state().reason()).isEqualTo("Incident");
    }

    /** The other transaction takes the account first and the row last. In the other order the two would block each other. */
    @Test
    void shouldTakeTheAccountOfTheAdminBeforeTheRow() throws Exception {
        var other = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.queryForList("SELECT id FROM account WHERE id = ? FOR UPDATE", adminId),
                () -> fixtureRows.update(
                        "UPDATE silent_mode SET reason = NULL WHERE organization_id = current_organization()"));

        var on = CompletableFuture.runAsync(OrganizationJobs.capture(() -> silentMode.turnOn("Incident", adminId)));
        other.commitAfter(on);
        on.get();

        assertThat(state().reason()).isEqualTo("Incident");
    }

    @Test
    void shouldRefuseTheChangeOfAnAccountThatIsNotActive() {
        fixtureRows.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", adminId);

        assertThatThrownBy(() -> silentMode.turnOn("Incident", adminId)).isInstanceOf(AccessDeniedException.class);

        assertThat(silentModeQuery.isSilentModeEngaged()).isFalse();
    }

    @Test
    void shouldRefuseABodyWithoutTheState() {
        SilentModeDTO on = body(change(admin, true, null, null));

        send(admin, Map.of("reason", "no state"), on.etag())
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(state()).isEqualTo(on);
    }

    private SilentModeDTO state() {
        var result = read(admin)
                .expectStatus()
                .isOk()
                .expectBody(SilentModeDTO.class)
                .returnResult();
        SilentModeDTO state = Objects.requireNonNull(result.getResponseBody());
        assertThat(result.getResponseHeaders().getETag()).isEqualTo(state.etag());
        return state;
    }

    private static SilentModeDTO body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(SilentModeDTO.class)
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

    private WebTestClient.ResponseSpec change(
            String token, boolean engaged, @Nullable String reason, @Nullable String etag) {
        return send(
                token,
                reason == null ? Map.of("engaged", engaged) : Map.of("engaged", engaged, "reason", reason),
                etag);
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
