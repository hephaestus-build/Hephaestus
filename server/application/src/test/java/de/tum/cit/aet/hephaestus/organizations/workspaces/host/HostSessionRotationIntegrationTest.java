package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient.problem;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.HostSessionController.HostSessionRefreshDTO;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.Pkce;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * An editor host's refresh (ADR 0175 rule 4 and ADR 0048): strict rotation, with a 60 second grace in which the previous
 * secret answers an access token only, a 30 day idle and a 90 day absolute lifetime, and the doors that refuse another kind's secret. Case table
 * section C. The two other kinds keep their behavior ({@code ClientSessionIntegrationTest}).
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostSessionRotationIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private MeterRegistry meters;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private String cookie;
    private long member;
    private HostSessionDTO first;
    private UUID sid;

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        cookie = host.signIn("host-rotation");
        member = McpAuthorizationFlow.accountId(cookie);
        first = host.pair(cookie);
        sid = sessionId(first.accessToken());
    }

    // C1
    @Test
    void shouldRotateTheSecretAndTheAccessTokenWhenTheCurrentSecretIsPresented() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());

        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(sessionId(second.accessToken())).isEqualTo(sid);
        accepted(second.accessToken());
        rejected(first.accessToken());
        assertThat(revokedAt(sid)).isNull();
    }

    // C2, C2b: the previous secret within the grace answers an access token only, and rotates and ends nothing
    @Test
    void shouldAnswerAnAccessTokenOnlyWhenThePreviousSecretComesWithinTheGrace() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        Object deadline = deadline(sid);
        double hits = graceHits();

        HostSessionRefreshDTO again = refreshed(first.refreshToken());

        assertThat(again.refreshToken()).isNull();
        assertThat(graceHits()).isEqualTo(hits + 1);
        assertThat(revokedAt(sid)).isNull();
        assertThat(deadline(sid)).isEqualTo(deadline);
        assertThat(sessionId(again.accessToken())).isEqualTo(sid);
        accepted(again.accessToken());
        accepted(second.accessToken());
        assertThat(listedSessionIds()).containsOnlyOnce(sid.toString());

        // The newest secret still rotates, and the access token of the grace ends with the generation it came from.
        HostSessionRefreshDTO third = refreshed(secret(second));
        accepted(third.accessToken());
        rejected(again.accessToken());
    }

    // C2c: an access token of an earlier grace is no rotation, so the last rotated secret is still the previous one
    @Test
    void shouldStillSeeThePreviousSecretWhenAnEarlierGraceIssuedAToken() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        refreshed(first.refreshToken());
        refreshed(secret(second));

        HostSessionRefreshDTO again = refreshed(secret(second));

        assertThat(again.refreshToken()).isNull();
        assertThat(revokedAt(sid)).isNull();
    }

    // C3: the previous secret after the grace ends the session, and the newest tokens with it
    @Test
    void shouldEndTheSessionWhenThePreviousSecretComesAfterTheGrace() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        ageRotations(Duration.ofMinutes(2));

        problem(host.refresh(first.refreshToken()), HttpStatus.UNAUTHORIZED);

        assertThat(revokedAt(sid)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT revoked_reason FROM client_session WHERE id = ?", String.class, sid))
                .isEqualTo("REFRESH_REUSE");
        rejected(second.accessToken());
        problem(host.refresh(secret(second)), HttpStatus.UNAUTHORIZED);
    }

    // C4: a secret older than the previous one, inside the grace, is a thief's: it ends the session
    @Test
    void shouldEndTheSessionWhenASecretOlderThanThePreviousOneComesWithinTheGrace() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        HostSessionRefreshDTO third = refreshed(secret(second));

        problem(host.refresh(first.refreshToken()), HttpStatus.UNAUTHORIZED);

        assertThat(revokedAt(sid)).isNotNull();
        rejected(third.accessToken());
    }

    // C4b: the grace follows the order of the rotations, never the time stamps of the rows: tied stamps
    @Test
    void shouldAnswerAnAccessTokenOnlyForThePreviousSecretWhenTheRotationsCarryTheSameTime() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        HostSessionRefreshDTO third = refreshed(secret(second));
        jdbc.update(
                "UPDATE issued_jwt SET revoked_at = TIMESTAMPTZ '2026-01-01 00:00:00+00',"
                        + " issued_at = TIMESTAMPTZ '2026-01-01 00:00:00+00'"
                        + " WHERE session_id = ? AND revoked_reason = 'ROTATE'",
                sid);

        HostSessionRefreshDTO again = refreshed(secret(second));

        assertThat(again.refreshToken()).isNull();
        assertThat(revokedAt(sid)).isNull();
        accepted(third.accessToken());
        problem(host.refresh(first.refreshToken()), HttpStatus.UNAUTHORIZED);
        assertThat(revokedAt(sid)).isNotNull();
    }

    // C4c: a server whose clock runs ahead stamped the older rotation later. The older secret is still refused.
    @Test
    void shouldRefuseTheOlderSecretWhenItsRotationCarriesALaterTime() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        HostSessionRefreshDTO third = refreshed(secret(second));
        jdbc.update(
                "UPDATE issued_jwt SET revoked_at = now() + interval '5 seconds'"
                        + " WHERE refresh_token_hash = ? AND session_id = ?",
                Pkce.hash(first.refreshToken()),
                sid);

        problem(host.refresh(first.refreshToken()), HttpStatus.UNAUTHORIZED);

        assertThat(revokedAt(sid)).isNotNull();
        rejected(third.accessToken());
    }

    // C4d: the previous secret inside the grace keeps its place when the rotation row carries an earlier time
    @Test
    void shouldAnswerAnAccessTokenOnlyForThePreviousSecretWhenItsRotationCarriesAnEarlierTime() {
        HostSessionRefreshDTO second = refreshed(first.refreshToken());
        refreshed(secret(second));
        jdbc.update(
                "UPDATE issued_jwt SET revoked_at = now() - interval '30 seconds'"
                        + " WHERE refresh_token_hash = ? AND session_id = ?",
                Pkce.hash(secret(second)),
                sid);

        HostSessionRefreshDTO again = refreshed(secret(second));

        assertThat(again.refreshToken()).isNull();
        assertThat(revokedAt(sid)).isNull();
    }

    // C5: two refreshes at once with one secret give one rotation and one access-only answer, and the session lives
    @Test
    void shouldRotateOnceAndAnswerTheOtherWithAnAccessTokenWhenTwoRefreshesArriveAtOnce() throws Exception {
        var start = new CountDownLatch(1);
        Callable<HostSessionRefreshDTO> refresh = () -> {
            assertThat(start.await(30, TimeUnit.SECONDS)).isTrue();
            return refreshed(first.refreshToken());
        };
        List<HostSessionRefreshDTO> answers;
        var executor = Executors.newFixedThreadPool(2);
        try {
            var left = executor.submit(refresh);
            var right = executor.submit(refresh);
            start.countDown();
            answers = List.of(left.get(30, TimeUnit.SECONDS), right.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertThat(answers).filteredOn(answer -> answer.refreshToken() != null).hasSize(1);
        assertThat(revokedAt(sid)).isNull();
        for (var answer : answers) accepted(answer.accessToken());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM issued_jwt WHERE session_id = ? AND revoked_at IS NULL"
                                + " AND refresh_token_hash IS NOT NULL",
                        Long.class,
                        sid))
                .isOne();
    }

    // C6: an unknown secret answers 401 and ends nothing
    @Test
    void shouldAnswerUnauthorizedAndEndNothingWhenTheSecretIsUnknown() {
        problem(host.refresh(Pkce.newSecret()), HttpStatus.UNAUTHORIZED);

        assertThat(revokedAt(sid)).isNull();
        accepted(first.accessToken());
    }

    // C7: after the idle lapse the refresh is refused
    @Test
    void shouldRefuseTheRefreshAfterTheIdleLapse() {
        jdbc.update(
                "UPDATE client_session SET session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)),
                sid);

        problem(host.refresh(first.refreshToken()), HttpStatus.UNAUTHORIZED);

        rejected(first.accessToken());
    }

    // C8: each refresh moves the idle deadline by 30 days, and never past 90 days after the pairing
    @Test
    void shouldMoveTheIdleDeadlineAtEachRefreshButNeverPastTheAbsoluteLifetime() {
        jdbc.update(
                "UPDATE client_session SET session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().plus(Duration.ofDays(1))),
                sid);

        HostSessionRefreshDTO moved = refreshed(first.refreshToken());

        assertThat(Duration.between(Instant.now(), moved.sessionExpiresAt()))
                .isBetween(
                        Duration.ofDays(30).minusMinutes(1), Duration.ofDays(30).plusMinutes(1));

        jdbc.update(
                "UPDATE client_session SET auth_time = ?, session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(80))),
                Timestamp.from(Instant.now().plus(Duration.ofDays(1))),
                sid);

        HostSessionRefreshDTO capped = refreshed(secret(moved));

        assertThat(Duration.between(Instant.now(), capped.sessionExpiresAt()))
                .isBetween(
                        Duration.ofDays(10).minusMinutes(1), Duration.ofDays(10).plusMinutes(1));

        jdbc.update(
                "UPDATE client_session SET auth_time = ?, session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(91))),
                Timestamp.from(Instant.now().minusSeconds(1)),
                sid);

        problem(host.refresh(secret(capped)), HttpStatus.UNAUTHORIZED);
    }

    // C9: a blocked account ends the session, so it cannot refresh; another account still can
    @Test
    void shouldRefuseTheRefreshOfABlockedAccountAndAllowAnother() {
        HostSessionRefreshDTO moved = refreshed(first.refreshToken());
        long admin = McpAuthorizationFlow.accountId(host.signIn("host-admin"));

        accountService.adminSetStatus(member, Account.Status.BLOCKED, admin);

        problem(host.refresh(secret(moved)), HttpStatus.UNAUTHORIZED);
        assertThat(revokedAt(sid)).isNotNull();
    }

    // C13: logout with the current secret, with a rotated-away secret and with an unknown secret
    @Test
    void shouldEndTheSessionOnLogoutWithTheCurrentOrARotatedAwaySecretAndAnswerTheSameForAnUnknownOne() {
        HostSessionDTO other = host.pair(cookie);
        UUID otherSid = sessionId(other.accessToken());
        HostSessionRefreshDTO second = refreshed(first.refreshToken());

        host.logout(Pkce.newSecret()).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(revokedAt(sid)).isNull();
        host.logout(first.refreshToken()).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(revokedAt(sid)).isNotNull();
        rejected(second.accessToken());
        host.logout(other.refreshToken()).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(revokedAt(otherSid)).isNotNull();
    }

    // C14: refresh and logout never accept the session cookie
    @Test
    void shouldRefuseRefreshAndLogoutThatCarryTheSessionCookie() {
        for (String uri : List.of("/host/session/refresh", "/host/session/logout")) {
            var refused = problem(
                    http.post()
                            .uri(uri)
                            .cookie(cookieName, cookie)
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(Map.of("refreshToken", first.refreshToken()))
                            .exchange(),
                    HttpStatus.BAD_REQUEST);
            assertThat(refused)
                    .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        }
        assertThat(revokedAt(sid)).isNull();
    }

    // C12 (host half): the host secret at the installed-client doors is refused or ignored, and ends nothing
    @Test
    void shouldRefuseTheHostSecretAtTheInstalledClientDoors() {
        installedClientDoor("/auth/client/refresh")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        installedClientDoor("/auth/client/logout").expectStatus().isNoContent().expectBody(Void.class);

        assertThat(revokedAt(sid)).isNull();
        accepted(first.accessToken());
        refreshed(first.refreshToken());
    }

    private WebTestClient.ResponseSpec installedClientDoor(String uri) {
        return http.post()
                .uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("refreshToken", first.refreshToken()))
                .exchange();
    }

    private HostSessionRefreshDTO refreshed(String refreshToken) {
        return Objects.requireNonNull(host.refresh(refreshToken)
                .expectStatus()
                .isOk()
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody(HostSessionRefreshDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static String secret(HostSessionRefreshDTO tokens) {
        return Objects.requireNonNull(tokens.refreshToken(), "a rotation answers a new secret");
    }

    private double graceHits() {
        var counter = meters.find("auth.client_session.rotation_grace")
                .tag("client_kind", "FIGMA_PLUGIN")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private Object deadline(UUID sessionId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT session_expires_at FROM client_session WHERE id = ?", Timestamp.class, sessionId));
    }

    private List<Object> listedSessionIds() {
        var sessions = Objects.requireNonNull(http.get()
                .uri("/user/sessions")
                .headers(headers -> headers.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .returnResult()
                .getResponseBody());
        return sessions.stream()
                .map(entry -> Objects.requireNonNull(entry.get("sessionId")))
                .toList();
    }

    private void accepted(String accessToken) {
        host.get(accessToken, "/host/workspaces").expectStatus().isOk().expectBody(Void.class);
    }

    private void rejected(String accessToken) {
        host.get(accessToken, "/host/workspaces")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    private static UUID sessionId(String accessToken) {
        return UUID.fromString(
                McpAuthorizationFlow.payload(accessToken).path("sid").asString());
    }

    /** Moves the end of every rotation of the session back, as if that long had passed. */
    private void ageRotations(Duration by) {
        jdbc.update(
                "UPDATE issued_jwt SET revoked_at = revoked_at - make_interval(secs => ?)"
                        + " WHERE session_id = ? AND revoked_reason = 'ROTATE'",
                by.toSeconds(),
                sid);
        jdbc.update(
                "UPDATE client_session SET rotated_at = rotated_at - make_interval(secs => ?) WHERE id = ?",
                by.toSeconds(),
                sid);
    }

    private @Nullable Object revokedAt(UUID sessionId) {
        return jdbc.queryForMap("SELECT revoked_at FROM client_session WHERE id = ?", sessionId)
                .get("revoked_at");
    }
}
