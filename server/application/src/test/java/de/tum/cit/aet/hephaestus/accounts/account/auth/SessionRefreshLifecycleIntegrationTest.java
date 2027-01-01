package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.JwtPrincipalFactory;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventRepository;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class SessionRefreshLifecycleIntegrationTest extends RealAuthIntegrationTest {

    private static final String XSRF_COOKIE = "__Host-XSRF-TOKEN";
    private static final String XSRF_HEADER = "X-XSRF-TOKEN";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private AuthSessionService sessions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private JwtSigningKeyService signingKeys;

    @Autowired
    private JwtPrincipalFactory principalFactory;

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private MeterRegistry meters;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @Test
    void userExposesAccessTokenExpiry() {
        Account account = accountRepository.save(new Account("Expiry Eddie"));
        String token = jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, null), null)
                .value();

        webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.accessTokenExpiresAt")
                .isNumber();
    }

    @Test
    void refreshRotatesTheSessionAndKeepsAppRequestsWorkingAcrossManyCycles() {
        Account account = accountRepository.save(new Account("Rolling Rosa"));
        String current = jwtIssuer
                .issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.session(Instant.now().plus(Duration.ofHours(12)), null),
                        null)
                .value();
        String csrf = fetchCsrfToken();

        for (int cycle = 1; cycle <= 5; cycle++) {
            getUser(current).expectStatus().isOk().expectBody(Void.class);

            String rotated = refreshAndReadNewCookie(current, csrf);

            assertThat(rotated)
                    .as("cycle %d: refresh must mint a NEW token", cycle)
                    .isNotEqualTo(current);
            getUser(rotated).expectStatus().isOk().expectBody(Void.class);
            getUser(current).expectStatus().isUnauthorized().expectBody(Void.class);

            current = rotated;
        }
    }

    /**
     * A reload or navigation can cut the refresh response after the rotation committed, so the browser
     * never stores the new cookie and still sends the one it had.
     */
    @Test
    void aSessionSurvivesARefreshWhoseResponseNeverArrived() {
        Account account = accountRepository.save(new Account("Cut-off Carla"));
        String held = jwtIssuer
                .issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.session(Instant.now().plus(Duration.ofHours(12)), null),
                        null)
                .value();
        String csrf = fetchCsrfToken();

        // The rotation commits, but its Set-Cookie never reaches the browser.
        refreshAndReadNewCookie(held, csrf);

        getUser(held).expectStatus().isOk().expectBody(Void.class);
        String recovered = refreshAndReadNewCookie(held, csrf);
        getUser(recovered).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldReturnTheSameUnusedSuccessorOnRepeatedRefresh() throws ParseException {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Idempotent refresh")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        var first = SignedJWT.parse(refreshAndReadNewCookie(held.value(), csrf)).getJWTClaimsSet();
        var second =
                SignedJWT.parse(refreshAndReadNewCookie(held.value(), csrf)).getJWTClaimsSet();

        assertThat(second.getJWTID()).isEqualTo(first.getJWTID());
        assertThat(second.getExpirationTime()).isEqualTo(first.getExpirationTime());
        assertThat(issuedJwtRepository
                        .findById(UUID.fromString(first.getJWTID()))
                        .orElseThrow()
                        .getRevokedAt())
                .isNull();
    }

    @Test
    void shouldReplaceAndRecordAnUnusedSuccessorAfterTheConcurrentRefreshWindow() throws ParseException {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Bounded reissue")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        String stale = refreshAndReadNewCookie(held.value(), csrf);
        UUID staleJti = UUID.fromString(SignedJWT.parse(stale).getJWTClaimsSet().getJWTID());
        // Age only this row instead of waiting for the concurrent-refresh window in real time.
        jdbc.update(
                "UPDATE issued_jwt SET issued_at = ? WHERE jti = ?",
                Timestamp.from(Instant.now().minusSeconds(31)),
                staleJti);
        Instant since = Instant.now();

        String replacement = refreshAndReadNewCookie(held.value(), csrf);

        assertThat(SignedJWT.parse(replacement).getJWTClaimsSet().getJWTID()).isNotEqualTo(staleJti.toString());
        webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + stale)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(issuedJwtRepository.findById(staleJti).orElseThrow().getRevokedReason())
                .hasToString("SUPERSEDED");
        assertThat(authEventRepository.findByAccountSince(accountId, since)).anySatisfy(event -> {
            assertThat(event.getEventType()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
            assertThat(event.getDetails()).contains("SUPERSEDED");
        });
    }

    @Test
    void shouldNeverRestartTheWindowAfterReplacingAnUnusedSuccessor() throws ParseException {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Fixed refresh window")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        UUID first = UUID.fromString(SignedJWT.parse(refreshAndReadNewCookie(held.value(), csrf))
                .getJWTClaimsSet()
                .getJWTID());
        jdbc.update(
                "UPDATE issued_jwt SET issued_at = ? WHERE jti = ?",
                Timestamp.from(Instant.now().minusSeconds(31)),
                first);

        String second = refreshAndReadNewCookie(held.value(), csrf);
        UUID secondJti =
                UUID.fromString(SignedJWT.parse(second).getJWTClaimsSet().getJWTID());
        String third = refreshAndReadNewCookie(held.value(), csrf);

        assertThat(secondJti).isNotEqualTo(first);
        assertThat(SignedJWT.parse(third).getJWTClaimsSet().getJWTID()).isNotEqualTo(secondJti.toString());
        assertThat(issuedJwtRepository.findById(first).orElseThrow().getRevokedReason())
                .isEqualTo(IssuedJwt.RevokedReason.SUPERSEDED);
        assertThat(issuedJwtRepository.findById(secondJti).orElseThrow().getRevokedReason())
                .isEqualTo(IssuedJwt.RevokedReason.SUPERSEDED);
        assertThat(issuedJwtRepository.findById(held.jti()).orElseThrow().getRevokedAt())
                .isNull();
    }

    @Test
    void shouldUseTheInjectedClockForTheRecordedAndSignedIssuanceTime() throws ParseException {
        Long account = Objects.requireNonNull(
                accountRepository.save(new Account("One issuance clock")).getId());
        Instant issuedAt = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.SECONDS);
        var issuer = new HephaestusJwtIssuer(
                signingKeys,
                issuedJwtRepository,
                accountRepository,
                principalFactory,
                authProperties,
                Clock.fixed(issuedAt, ZoneOffset.UTC));

        var token = Objects.requireNonNull(
                tx.execute(status -> issuer.issue(account, TokenConstraints.session(null, null), null)));

        assertThat(issuedJwtRepository.findById(token.jti()).orElseThrow().getIssuedAt())
                .isEqualTo(issuedAt);
        assertThat(SignedJWT.parse(token.value()).getJWTClaimsSet().getIssueTime())
                .isEqualTo(Date.from(issuedAt));
    }

    @Test
    void shouldKeepItsOwnWindowWhenAnotherAccountHasACorruptPredecessorLink() throws ParseException {
        Long account = Objects.requireNonNull(
                accountRepository.save(new Account("Owner renewal")).getId());
        Long other = Objects.requireNonNull(
                accountRepository.save(new Account("Other renewal")).getId());
        var constraints = TokenConstraints.session(Instant.now().plusSeconds(3600), null);
        var held = jwtIssuer.issue(account, constraints, null);
        var foreign = jwtIssuer.issueSuccessor(other, constraints, held.jti(), null);
        jdbc.update(
                "UPDATE issued_jwt SET issued_at = ? WHERE jti = ?",
                Timestamp.from(Instant.now().minusSeconds(31)),
                foreign.jti());
        String csrf = fetchCsrfToken();

        var first = SignedJWT.parse(refreshAndReadNewCookie(held.value(), csrf)).getJWTClaimsSet();
        var second =
                SignedJWT.parse(refreshAndReadNewCookie(held.value(), csrf)).getJWTClaimsSet();

        assertThat(first.getSubject()).isEqualTo(account.toString());
        assertThat(second.getJWTID()).isEqualTo(first.getJWTID());
        assertThat(issuedJwtRepository.findById(foreign.jti()).orElseThrow().getRevokedAt())
                .isNull();
    }

    @Test
    void aRefreshWithTheHeldTokenReissuesTheSuccessorThatNeverArrived() {
        Instant since = Instant.now();
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Replaced Rita")).getId());
        HephaestusJwtIssuer.Token held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plus(Duration.ofHours(12)), null), null);
        String csrf = fetchCsrfToken();

        String lost = refreshAndReadNewCookie(held.value(), csrf);
        String replacement = refreshAndReadNewCookie(held.value(), csrf);

        getUser(lost).expectStatus().isOk().expectBody(Void.class);
        getUser(replacement).expectStatus().isOk().expectBody(Void.class);
        assertThat(authEventRepository.findByAccountSince(accountId, since))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.TOKEN_REFRESH)
                .extracting(AuthEvent::getDetails)
                .containsExactlyInAnyOrder(null, "{\"reason\":\"SUCCESSOR_REISSUED\"}");
    }

    @Test
    void aSuccessorsFirstUseRetiresItsPredecessorAndALateRequestIsRecordedOnce() {
        Instant since = Instant.now();
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Reused Rudi")).getId());
        HephaestusJwtIssuer.Token held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plus(Duration.ofHours(12)), null), null);
        String successor = refreshAndReadNewCookie(held.value(), fetchCsrfToken());

        getUser(held.value()).expectStatus().isOk().expectBody(Void.class);
        getUser(successor).expectStatus().isOk().expectBody(Void.class);

        IssuedJwt predecessorRow = issuedJwtRepository.findById(held.jti()).orElseThrow();
        assertThat(predecessorRow.getRevokedReason()).isEqualTo(IssuedJwt.RevokedReason.ROTATE);
        assertThat(issuedJwtRepository.findActiveByAccountId(accountId, Instant.now()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getPredecessorJti()).isEqualTo(held.jti());
                    assertThat(row.getUsedAt()).isNotNull();
                });

        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        assertThat(authEventRepository.findByAccountSince(accountId, since))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.JWT_REVOKED)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE);
                    assertThat(event.getFailureReason()).isEqualTo("rotated_token_presented");
                });
    }

    @Test
    void theAbsoluteSessionCeilingCapsTheTokenAndSurvivesRefresh() {
        Account account = accountRepository.save(new Account("Capped Cathy"));
        long ceiling = Instant.now().getEpochSecond() + 120;
        String token = jwtIssuer
                .issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.session(Instant.ofEpochSecond(ceiling), null),
                        null)
                .value();

        assertUserExpiryNear(token, ceiling);

        String rotated = refreshAndReadNewCookie(token, fetchCsrfToken());
        assertUserExpiryNear(rotated, ceiling);
    }

    @Test
    void shouldRefuseRefreshWithAStolenPredecessorAfterTheBrowserUsesItsSuccessor() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Replay")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        String current = refreshAndReadNewCookie(held.value(), csrf);
        getUser(current).expectStatus().isOk().expectBody(Void.class);

        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        webTestClient
                .post()
                .uri("/auth/refresh")
                .header(HttpHeaders.COOKIE, cookieName + "=" + held.value() + "; " + XSRF_COOKIE + "=" + csrf)
                .header(XSRF_HEADER, csrf)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .doesNotExist(HttpHeaders.SET_COOKIE)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(401);

        getUser(current).expectStatus().isOk().expectBody(Void.class);
        assertThat(authEventRepository.findByAccountSince(accountId, Instant.EPOCH))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.JWT_REVOKED)
                .extracting(AuthEvent::getFailureReason)
                .containsExactlyInAnyOrder("rotated_token_presented", "browser_token_reuse");
    }

    @Test
    void shouldNeverExtendThePredecessorsOwnExpiryWhileItsSuccessorIsUnused() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Expiry boundary")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String successor = refreshAndReadNewCookie(held.value(), fetchCsrfToken());
        IssuedJwt row = issuedJwtRepository.findById(held.jti()).orElseThrow();
        row.setExpiresAt(Instant.now().minusSeconds(1));
        issuedJwtRepository.saveAndFlush(row);

        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        issuedJwtRepository.deleteById(held.jti());
        getUser(successor).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldEndAnUnusedSuccessorWhenTheBrowserLogsOutWithItsPredecessor() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Logout")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String successor = refreshAndReadNewCookie(held.value(), fetchCsrfToken());

        sessions.logout(accountId, held.jti(), null, new MockHttpServletResponse());

        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        getUser(successor).expectStatus().isUnauthorized().expectBody(Void.class);
    }

    @Test
    void shouldEndOnlyTheOwnedBrowserAndItsUnusedSuccessorWhenASessionIsRevoked() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Session owner")).getId());
        Long otherId = Objects.requireNonNull(
                accountRepository.save(new Account("Other account")).getId());
        var held = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String successor = refreshAndReadNewCookie(held.value(), fetchCsrfToken());

        assertThatThrownBy(() -> sessions.revokeSession(otherId, held.jti()))
                .isInstanceOf(EntityNotFoundException.class);
        getUser(held.value()).expectStatus().isOk().expectBody(Void.class);
        sessions.revokeSession(accountId, held.jti());

        getUser(held.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        getUser(successor).expectStatus().isUnauthorized().expectBody(Void.class);
    }

    @Test
    void aBrowserSessionKeepsItsIdAcrossRefreshes() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Steady Stella")).getId());
        var signIn = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        UUID sessionId = onlySession(accountId).sessionId();

        String second = refreshAndReadNewCookie(signIn.value(), csrf);
        getUser(second).expectStatus().isOk().expectBody(Void.class);
        String third = refreshAndReadNewCookie(second, csrf);
        getUser(third).expectStatus().isOk().expectBody(Void.class);

        AuthSessionService.SessionEntry entry = onlySession(accountId);
        assertThat(sessionId).isEqualTo(signIn.jti());
        assertThat(entry.sessionId()).isEqualTo(sessionId);
        assertThat(entry.jti()).isNotEqualTo(signIn.jti());
    }

    @Test
    void signingOutABrowserByItsSessionIdAfterARefreshEndsEveryTokenOfIt() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Signed-out Sam")).getId());
        var signIn = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        String second = refreshAndReadNewCookie(signIn.value(), csrf);
        getUser(second).expectStatus().isOk().expectBody(Void.class);
        // The browser asked again and has not used the answer yet: an unused successor of the same session.
        String unused = refreshAndReadNewCookie(second, csrf);

        sessions.revokeSession(accountId, onlySession(accountId).sessionId());

        getUser(second).expectStatus().isUnauthorized().expectBody(Void.class);
        getUser(unused).expectStatus().isUnauthorized().expectBody(Void.class);
        assertThat(sessions.activeSessions(accountId)).isEmpty();
    }

    @Test
    void aBrowserSessionKeepsItsIdAndCanBeSignedOutAfterTheCleanupRemovesItsFirstToken() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Swept Sue")).getId());
        var signIn = jwtIssuer.issue(
                accountId, TokenConstraints.session(Instant.now().plusSeconds(3600), null), null);
        String csrf = fetchCsrfToken();
        String second = refreshAndReadNewCookie(signIn.value(), csrf);
        getUser(second).expectStatus().isOk().expectBody(Void.class);
        String third = refreshAndReadNewCookie(second, csrf);
        getUser(third).expectStatus().isOk().expectBody(Void.class);

        // The first token expires and the daily cleanup removes it while the session goes on.
        jdbc.update(
                "UPDATE issued_jwt SET expires_at = ? WHERE jti = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(2))),
                signIn.jti());
        tx.executeWithoutResult(status -> issuedJwtRepository.deleteExpiredBefore(Instant.now()));
        assertThat(issuedJwtRepository.findById(signIn.jti())).isEmpty();

        assertThat(onlySession(accountId).sessionId()).isEqualTo(signIn.jti());
        sessions.revokeSession(accountId, signIn.jti());
        getUser(third).expectStatus().isUnauthorized().expectBody(Void.class);
    }

    @Test
    void signingOutAnUnknownSessionIdIsNotFound() {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Unknown Uma")).getId());

        assertThatThrownBy(() -> sessions.revokeSession(accountId, UUID.randomUUID()))
                .isInstanceOf(EntityNotFoundException.class);
    }

    /** The insert fails in the database. The writer counts it, and the sign-out answers that it ended nothing. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndNoSessionWhenItsSignOutCannotBeAudited(boolean everywhere) {
        Long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Unaudited Uli")).getId());
        var caller = jwtIssuer.issue(accountId, TokenConstraints.session(null, Instant.now()), null);
        var other = jwtIssuer.issue(accountId, TokenConstraints.session(null, Instant.now()), null);
        var third = jwtIssuer.issue(accountId, TokenConstraints.session(null, Instant.now()), null);
        String path = "/user/sessions" + (everywhere ? "" : "/" + other.jti());
        double failuresBefore = auditFailures();
        var owner = RealAuthDatasource.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION test_refuse_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'test refuses the audit row'; END $$;
                CREATE TRIGGER test_refuse_audit BEFORE INSERT ON auth_event
                   FOR EACH ROW WHEN (NEW.account_id=%d) EXECUTE FUNCTION test_refuse_audit();
                """.formatted(accountId));
        try {
            signOut(path, caller.value())
                    .expectStatus()
                    .isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("The audit trail is unavailable. Try again in a moment.");
        } finally {
            owner.execute("DROP TRIGGER test_refuse_audit ON auth_event; DROP FUNCTION test_refuse_audit();");
        }
        // No session ended, not even one of several that an account-wide sign-out reaches first.
        getUser(other.value()).expectStatus().isOk().expectBody(Void.class);
        getUser(third.value()).expectStatus().isOk().expectBody(Void.class);
        assertThat(revocationsOf(accountId)).isZero();
        assertThat(auditFailures() - failuresBefore).isEqualTo(1.0);

        signOut(path, caller.value()).expectStatus().isNoContent().expectBody(Void.class);
        getUser(other.value()).expectStatus().isUnauthorized().expectBody(Void.class);
        getUser(third.value()).expectStatus().isEqualTo(everywhere ? 401 : 200).expectBody(Void.class);
        assertThat(revocationsOf(accountId)).isOne();
    }

    private double auditFailures() {
        return meters.get("auth.audit.write_failed").counter().count();
    }

    private WebTestClient.ResponseSpec signOut(String path, String token) {
        return webTestClient
                .delete()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    /** The sign-outs on record. A later request with the ended token adds a JWT_REVOKED row of its own, as a FAILURE. */
    private long revocationsOf(Long accountId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type='JWT_REVOKED' AND result='SUCCESS' AND account_id=?",
                Long.class,
                accountId));
    }

    private AuthSessionService.SessionEntry onlySession(Long accountId) {
        List<AuthSessionService.SessionEntry> active = sessions.activeSessions(accountId);
        assertThat(active).hasSize(1);
        return active.getFirst();
    }

    private void assertUserExpiryNear(String token, long expectedEpochSeconds) {
        getUser(token)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.accessTokenExpiresAt")
                .value(v -> assertThat(((Number) v).longValue())
                        .isBetween(expectedEpochSeconds - 5, expectedEpochSeconds + 2));
    }

    private WebTestClient.ResponseSpec getUser(String token) {
        return webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + token)
                .exchange();
    }

    private String refreshAndReadNewCookie(String token, String csrf) {
        var result = webTestClient
                .post()
                .uri("/auth/refresh")
                .header(HttpHeaders.COOKIE, cookieName + "=" + token + "; " + XSRF_COOKIE + "=" + csrf)
                .header(XSRF_HEADER, csrf)
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class);
        ResponseCookie rotated = result.getResponseCookies().getFirst(cookieName);
        assertThat(rotated).as("refresh must Set-Cookie a new access token").isNotNull();
        return rotated.getValue();
    }

    private String fetchCsrfToken() {
        var result = webTestClient
                .get()
                .uri("/identity-providers")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        List<ResponseCookie> cookies = result.getResponseCookies().get(XSRF_COOKIE);
        assertThat(cookies).as("XSRF-TOKEN cookie issued on safe GET").isNotEmpty();
        assertNotNull(cookies);
        return cookies.get(0).getValue();
    }
}
