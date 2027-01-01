package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

class AuthSessionServiceTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-06-02T10:00:00Z");

    private static final Instant AUTH_TIME = NOW.minus(Duration.ofMinutes(3));

    private static final Instant SESSION_CEILING = NOW.plus(Duration.ofHours(6));

    private static final long ACCOUNT_ID = 42L;

    private IssuedJwtRepository issuedJwtRepository;
    private AccountRepository accountRepository;
    private HephaestusJwtIssuer jwtIssuer;
    private AuthEventWriter authEventWriter;
    private ClientSessionService clientSessionService;
    private SessionRevocation sessionRevocation;
    private SimpleMeterRegistry meterRegistry;
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private AuthSessionService service;

    @BeforeEach
    void setUp() {
        issuedJwtRepository = mock(IssuedJwtRepository.class);
        accountRepository = mock(AccountRepository.class);
        jwtIssuer = mock(HephaestusJwtIssuer.class);
        AuthProperties properties = mock(AuthProperties.class);
        authEventWriter = mock(AuthEventWriter.class);
        lenient().when(authEventWriter.writeNowInCurrentTransaction(any())).thenReturn(true);
        AuthEventLogger eventLogger = new AuthEventLogger(authEventWriter, _ -> null);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        meterRegistry = new SimpleMeterRegistry();

        lenient().when(properties.cookieName()).thenReturn("__Host-HEPHAESTUS_AT");
        lenient().when(properties.cookieSecure()).thenReturn(true);

        clientSessionService = mock(ClientSessionService.class);
        sessionRevocation = mock(SessionRevocation.class);
        service = new AuthSessionService(
                issuedJwtRepository,
                accountRepository,
                jwtIssuer,
                eventLogger,
                clientSessionService,
                sessionRevocation,
                properties,
                clock,
                new AuthMetrics(meterRegistry),
                journal);
    }

    private double refreshResult(String tag) {
        var counter = meterRegistry
                .find("auth.token.refresh.result")
                .tag("result", tag)
                .counter();
        return counter == null ? 0.0 : counter.count();
    }

    @Test
    void shouldProtectBothIssuedAndClearedAccessCookies() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.setCookie(
                response, new HephaestusJwtIssuer.Token("access-token", UUID.randomUUID(), NOW.plusSeconds(900)));
        service.clearCookie(response);

        assertThat(response.getCookies()).hasSize(2);
        for (Cookie cookie : response.getCookies()) {
            assertThat(cookie.getSecure()).isTrue();
            assertThat(cookie.isHttpOnly()).isTrue();
            assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
            assertThat(cookie.getPath()).isEqualTo("/");
            assertThat(cookie.getDomain()).isNull();
        }
        assertThat(response.getCookies()[0].getMaxAge()).isEqualTo(900);
        assertThat(response.getCookies()[1].getMaxAge()).isZero();
    }

    private static void assertCookieCleared(MockHttpServletResponse response) {
        Cookie cookie = response.getCookie("__Host-HEPHAESTUS_AT");
        assertThat(cookie)
                .as("session-ending path must clear the access cookie")
                .isNotNull();
        assertThat(cookie.getMaxAge()).isZero();
        assertThat(cookie.getValue()).isEmpty();
    }

    private AuthEventData capturedEvent() {
        ArgumentCaptor<AuthEventData> captor = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(captor.capture());
        return captor.getValue();
    }

    /** The event that was staged with the sign-out, not written beside it. */
    private AuthEventData stagedEvent() {
        ArgumentCaptor<AuthEventData> captor = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).writeNowInCurrentTransaction(captor.capture());
        verify(authEventWriter, never()).write(any());
        return captor.getValue();
    }

    private static TokenConstraints ctx(@Nullable Instant sessionExpiresAt) {
        return TokenConstraints.session(sessionExpiresAt, AUTH_TIME);
    }

    private void presentingTokenIsActive(UUID jti) {
        when(issuedJwtRepository.findActive(eq(jti), any()))
                .thenReturn(Optional.of(new IssuedJwt(jti, ACCOUNT_ID, NOW, SESSION_CEILING)));
    }

    private static HephaestusJwtIssuer.Token freshToken() {
        return new HephaestusJwtIssuer.Token("fresh-token", UUID.randomUUID(), NOW.plus(Duration.ofMinutes(15)));
    }

    @Test
    void logout_revokesPresentingTokenAndAuditsLogout() {
        UUID jti = UUID.randomUUID();
        when(issuedJwtRepository.revokeOwned(eq(jti), eq(ACCOUNT_ID), any(), eq(IssuedJwt.RevokedReason.LOGOUT)))
                .thenReturn(1);

        MockHttpServletResponse response = new MockHttpServletResponse();
        service.logout(ACCOUNT_ID, jti, null, response);

        verify(issuedJwtRepository).revokeOwned(eq(jti), eq(ACCOUNT_ID), any(), eq(IssuedJwt.RevokedReason.LOGOUT));
        verify(issuedJwtRepository).revokeBrowserDescendants(eq(ACCOUNT_ID), eq(jti), any(), eq("LOGOUT"));
        verify(journal)
                .record(
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of("accountId", ACCOUNT_ID, "target", "TOKEN", "through", NOW, "tokenId", jti));
        assertCookieCleared(response);
        AuthEventData event = capturedEvent();
        assertThat(event.type()).isEqualTo(AuthEvent.EventType.LOGOUT);
        assertThat(event.result()).isEqualTo(AuthEvent.Result.SUCCESS);
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    void shouldEndTheWholeClientSessionAndSetNoCookieWhenTheTokenCarriesASid() {
        UUID jti = UUID.randomUUID();
        UUID sid = UUID.randomUUID();

        MockHttpServletResponse response = new MockHttpServletResponse();
        service.logout(ACCOUNT_ID, jti, sid, response);

        verify(clientSessionService).endSession(ACCOUNT_ID, sid, IssuedJwt.RevokedReason.LOGOUT);
        assertThat(response.getCookies()).isEmpty();
    }

    @Test
    void shouldEndTheWholeClientSessionWhenSignedOutByItsSessionId() {
        UUID sid = UUID.randomUUID();
        when(clientSessionService.isSessionOf(ACCOUNT_ID, sid)).thenReturn(true);
        when(clientSessionService.endSession(ACCOUNT_ID, sid, IssuedJwt.RevokedReason.SELF_REVOKE))
                .thenReturn(true);

        service.revokeSession(ACCOUNT_ID, sid);

        verify(clientSessionService).endSession(ACCOUNT_ID, sid, IssuedJwt.RevokedReason.SELF_REVOKE);
        verify(issuedJwtRepository, never()).revokeBrowserSession(any(), any(), any(), any());
        AuthEventData event = stagedEvent();
        assertThat(event.type()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
        assertThat(event.result()).isEqualTo(AuthEvent.Result.SUCCESS);
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(event.actingAccountId()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    void revokeSession_endsEveryTokenOfABrowserSessionAndJournalsIt() {
        UUID browserSession = UUID.randomUUID();
        when(issuedJwtRepository.existsByAccountIdAndBrowserSessionId(ACCOUNT_ID, browserSession))
                .thenReturn(true);
        when(issuedJwtRepository.revokeBrowserSession(
                        eq(ACCOUNT_ID), eq(browserSession), any(), eq(IssuedJwt.RevokedReason.SELF_REVOKE)))
                .thenReturn(2);

        service.revokeSession(ACCOUNT_ID, browserSession);

        verify(accountRepository).lockStatusForUpdate(ACCOUNT_ID);
        verify(journal)
                .record(
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of(
                                "accountId",
                                ACCOUNT_ID,
                                "through",
                                NOW,
                                "target",
                                "BROWSER_SESSION",
                                "browserSessionId",
                                browserSession));
        AuthEventData event = stagedEvent();
        assertThat(event.type()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
        assertThat(event.details()).isEqualTo("{\"reason\":\"SELF_REVOKE\"}");
    }

    @Test
    void shouldRefuseBothSignOutsWhenTheAuditRowCannotBeStaged() {
        UUID sid = UUID.randomUUID();
        when(clientSessionService.isSessionOf(ACCOUNT_ID, sid)).thenReturn(true);
        when(authEventWriter.writeNowInCurrentTransaction(any())).thenReturn(false);

        assertThatThrownBy(() -> service.revokeSession(ACCOUNT_ID, sid))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> service.revokeAllExcept(ACCOUNT_ID, UUID.randomUUID(), null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void revokeSession_ofAnIdThatIsNotOneOfTheAccountsSessions_isNotFound() {
        UUID foreign = UUID.randomUUID();

        assertThatThrownBy(() -> service.revokeSession(ACCOUNT_ID, foreign))
                .isInstanceOf(EntityNotFoundException.class);
        verify(clientSessionService, never()).endSession(any(), any(), any());
        verify(issuedJwtRepository, never()).revokeBrowserSession(any(), any(), any(), any());
    }

    @Test
    void activeSessions_showsABrowserOnceWhileItsSuccessorIsUnused() {
        UUID held = UUID.randomUUID();
        IssuedJwt live = new IssuedJwt(held, ACCOUNT_ID, NOW, SESSION_CEILING);
        live.setBrowserSessionId(held);
        IssuedJwt unused = new IssuedJwt(UUID.randomUUID(), ACCOUNT_ID, NOW, SESSION_CEILING);
        unused.setPredecessorJti(held);
        unused.setBrowserSessionId(held);
        when(issuedJwtRepository.findActiveByAccountId(eq(ACCOUNT_ID), any())).thenReturn(List.of(live, unused));

        assertThat(service.activeSessions(ACCOUNT_ID))
                .extracting(AuthSessionService.SessionEntry::jti, AuthSessionService.SessionEntry::sessionId)
                .containsExactly(tuple(held, held));
    }

    @Test
    void shouldKeepTheCallersWholeClientSessionWhenSigningOutEverywhereElse() {
        UUID jti = UUID.randomUUID();
        UUID sid = UUID.randomUUID();

        service.revokeAllExcept(ACCOUNT_ID, jti, sid);
        service.revokeAllExcept(ACCOUNT_ID, jti, null);

        verify(sessionRevocation).revokeAccount(ACCOUNT_ID, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, null, sid);
        verify(sessionRevocation).revokeAccount(ACCOUNT_ID, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, jti, null);
    }

    @Test
    void refresh_whenTheSessionCeilingHasPassed_endsTheSession() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(service.refresh(
                        ACCOUNT_ID,
                        jti,
                        ctx(NOW.minus(Duration.ofSeconds(1))),
                        mock(HttpServletRequest.class),
                        response))
                .isFalse();

        assertThat(refreshResult("noop")).isEqualTo(1.0);
        assertCookieCleared(response);
        verify(issuedJwtRepository).revokeOwned(eq(jti), eq(ACCOUNT_ID), any(), eq(IssuedJwt.RevokedReason.LOGOUT));
        verify(jwtIssuer, never()).issueSuccessor(any(), any(), any(), any());
    }

    @Test
    void refresh_whenASuccessorsFirstUseRetiredThePresentingToken_writesNoCookie() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        when(issuedJwtRepository.findActive(eq(jti), any())).thenReturn(Optional.empty());

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(service.refresh(ACCOUNT_ID, jti, ctx(SESSION_CEILING), mock(HttpServletRequest.class), response))
                .isTrue();

        assertThat(refreshResult("noop")).isEqualTo(1.0);
        assertThat(refreshResult("success")).isZero();
        assertThat(response.getCookies()).isEmpty();
        verify(jwtIssuer, never()).issueSuccessor(any(), any(), any(), any());
    }

    @Test
    void refresh_whenAccountNotActive_recordsInactiveAndDoesNotReMint() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(false);
        when(issuedJwtRepository.revokeOwned(
                        eq(jti), eq(ACCOUNT_ID), any(), eq(IssuedJwt.RevokedReason.ACCOUNT_INACTIVE)))
                .thenReturn(1);

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(service.refresh(ACCOUNT_ID, jti, ctx(SESSION_CEILING), mock(HttpServletRequest.class), response))
                .isFalse();

        assertThat(refreshResult("inactive")).isEqualTo(1.0);
        assertCookieCleared(response);
        verify(issuedJwtRepository)
                .revokeOwned(eq(jti), eq(ACCOUNT_ID), any(), eq(IssuedJwt.RevokedReason.ACCOUNT_INACTIVE));
        verify(issuedJwtRepository)
                .revokeUnusedSuccessors(eq(ACCOUNT_ID), eq(jti), any(), eq(IssuedJwt.RevokedReason.ACCOUNT_INACTIVE));
        verify(jwtIssuer, never()).issueSuccessor(any(), any(), any(), any());
    }

    @Test
    void refresh_issuesASuccessorAndKeepsThePresentingTokenUntilTheSuccessorIsUsed() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);
        when(jwtIssuer.issueSuccessor(any(), any(), eq(jti), any())).thenReturn(freshToken());

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(service.refresh(ACCOUNT_ID, jti, ctx(SESSION_CEILING), mock(HttpServletRequest.class), response))
                .isTrue();

        assertThat(refreshResult("success")).isEqualTo(1.0);
        var cookie = response.getCookie("__Host-HEPHAESTUS_AT");
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEqualTo("fresh-token");
        AuthEventData event = capturedEvent();
        assertThat(event.type()).isEqualTo(AuthEvent.EventType.TOKEN_REFRESH);
        assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(event.details()).isNull();
    }

    @Test
    void refresh_whenTheSuccessorWasNeverUsed_reissuesIt() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);
        IssuedJwt successor = new IssuedJwt(UUID.randomUUID(), ACCOUNT_ID, NOW, SESSION_CEILING);
        successor.setPredecessorJti(jti);
        when(issuedJwtRepository.findUnusedSuccessor(eq(ACCOUNT_ID), eq(jti))).thenReturn(Optional.of(successor));
        when(jwtIssuer.resignSuccessor(eq(ACCOUNT_ID), eq(successor), any())).thenReturn(freshToken());

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(service.refresh(ACCOUNT_ID, jti, ctx(SESSION_CEILING), mock(HttpServletRequest.class), response))
                .isTrue();

        assertThat(response.getCookie("__Host-HEPHAESTUS_AT")).isNotNull();
        verify(jwtIssuer, never()).issueSuccessor(any(), any(), any(), any());
        AuthEventData event = capturedEvent();
        assertThat(event.type()).isEqualTo(AuthEvent.EventType.TOKEN_REFRESH);
        assertThat(event.result()).isEqualTo(AuthEvent.Result.SUCCESS);
        assertThat(event.details()).isEqualTo("{\"reason\":\"SUCCESSOR_REISSUED\"}");
    }

    @ParameterizedTest
    @CsvSource({"30,3600", "1,0"})
    void shouldReplaceTheUnusedSuccessorAtTheWindowOrExpiryBoundary(long ageSeconds, long validForSeconds) {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);
        var unused = new IssuedJwt(UUID.randomUUID(), ACCOUNT_ID, NOW, NOW.plusSeconds(validForSeconds));
        unused.setPredecessorJti(jti);
        when(issuedJwtRepository.findUnusedSuccessor(ACCOUNT_ID, jti)).thenReturn(Optional.of(unused));
        when(issuedJwtRepository.findFirstSuccessorIssuedAt(ACCOUNT_ID, jti))
                .thenReturn(Optional.of(NOW.minusSeconds(ageSeconds)));
        when(jwtIssuer.issueSuccessor(any(), any(), eq(jti), any())).thenReturn(freshToken());
        var response = new MockHttpServletResponse();

        assertThat(service.refresh(ACCOUNT_ID, jti, ctx(SESSION_CEILING), mock(HttpServletRequest.class), response))
                .isTrue();

        assertThat(Objects.requireNonNull(response.getCookie("__Host-HEPHAESTUS_AT"))
                        .getValue())
                .isEqualTo("fresh-token");
        verify(issuedJwtRepository).revokeUnusedSuccessors(ACCOUNT_ID, jti, NOW, IssuedJwt.RevokedReason.SUPERSEDED);
        assertThat(capturedEvent().details()).isEqualTo("{\"reason\":\"SUCCESSOR_UNUSED_REPLACED\"}");
    }

    @Test
    void refresh_carriesTheOriginalSignInTimeForward() {
        UUID jti = UUID.randomUUID();
        Instant ceiling = NOW.plus(Duration.ofHours(6));
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);
        when(jwtIssuer.issueSuccessor(any(), any(), any(), any())).thenReturn(freshToken());

        service.refresh(ACCOUNT_ID, jti, ctx(ceiling), mock(HttpServletRequest.class), new MockHttpServletResponse());

        verify(jwtIssuer)
                .issueSuccessor(
                        any(),
                        eq(TokenConstraints.session(ceiling, AUTH_TIME)),
                        eq(jti),
                        any(HttpServletRequest.class));
    }

    @Test
    void refresh_whenReMintThrows_recordsErrorAndPropagates() {
        UUID jti = UUID.randomUUID();
        when(accountRepository.lockForIssuance(ACCOUNT_ID)).thenReturn(true);
        presentingTokenIsActive(jti);
        when(jwtIssuer.issueSuccessor(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("signing key unavailable"));

        assertThatThrownBy(() -> service.refresh(
                        ACCOUNT_ID,
                        jti,
                        ctx(SESSION_CEILING),
                        mock(HttpServletRequest.class),
                        new MockHttpServletResponse()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(refreshResult("error")).isEqualTo(1.0);
        assertThat(refreshResult("success")).isZero();
        var timer = meterRegistry.find("auth.token.refresh").timer();
        assertThat(timer).isNotNull();
        assertThat(timer.count()).isEqualTo(1L);
    }
}
