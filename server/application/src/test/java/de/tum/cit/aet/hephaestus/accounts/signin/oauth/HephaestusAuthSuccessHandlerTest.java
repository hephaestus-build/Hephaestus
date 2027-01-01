package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClient;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.stepup.StepUpRequiredException;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

class HephaestusAuthSuccessHandlerTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private static final String COOKIE_NAME = "__Host-HEPHAESTUS_AT";
    private static final String EXTENSION_ID = "ijkajblcbajjpjbknfgdiiiljipafiko";
    private static final String CALLBACK = "https://" + EXTENSION_ID + ".chromiumapp.org/callback";
    private static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    private AccountProvisioningService provisioningService;
    private HephaestusJwtIssuer jwtIssuer;
    private ClientSessionService clientSessionService;
    private AuthProperties authProperties;
    private AuthIntentCookie authIntentCookie;
    private AuthEventWriter authEventWriter;
    private IdentityAuthentication identityLinkAuthentication;
    private HephaestusAuthSuccessHandler handler;

    @BeforeEach
    void setUp() {
        provisioningService = mock(AccountProvisioningService.class);
        jwtIssuer = mock(HephaestusJwtIssuer.class);
        clientSessionService = mock(ClientSessionService.class);
        authIntentCookie = mock(AuthIntentCookie.class);
        authEventWriter = mock(AuthEventWriter.class);
        identityLinkAuthentication = mock(IdentityAuthentication.class);
        authProperties = mock(AuthProperties.class);
        lenient().when(authProperties.cookieName()).thenReturn(COOKIE_NAME);
        lenient().when(authProperties.sessionMaxLifetime()).thenReturn(Duration.ofHours(12));
        lenient().when(authIntentCookie.read(any())).thenReturn(null);

        handler = handler(List.of(EXTENSION_ID));
    }

    private HephaestusAuthSuccessHandler handler(List<String> registeredExtensionIds) {
        return new HephaestusAuthSuccessHandler(
                provisioningService,
                jwtIssuer,
                authIntentCookie,
                authProperties,
                new AuthEventLogger(authEventWriter, _ -> null),
                identityLinkAuthentication,
                clientSessionService,
                new InstalledClientRegistry(AuthPropertiesFixture.withBrowserExtensionIds(registeredExtensionIds)),
                Clock.fixed(NOW, ZoneOffset.UTC),
                CookieCsrfTokenRepository.withHttpOnlyFalse(),
                boundProvisioning(),
                /* webappBaseUrl */ "");
    }

    /** The provider row binding has its own integration tests; here it runs provisioning as it is. */
    @SuppressWarnings("unchecked")
    private static ProviderBinding boundProvisioning() {
        ProviderBinding binding = mock(ProviderBinding.class);
        lenient()
                .when(binding.provision(any(), any()))
                .thenAnswer(call -> ((Supplier<Object>) call.getArgument(1)).get());
        return binding;
    }

    private static AuthIntentCookie.Intent clientIntent() {
        return AuthIntentCookie.Intent.client(
                new AuthIntentCookie.Intent.ClientRequest(EXTENSION_ID, CALLBACK, CHALLENGE, "state-1"));
    }

    @Test
    void shouldRedirectAHandoffCodeToTheCallbackAndSetNoCookieWhenAClientSignsIn() throws Exception {
        Account account = account(Account.Status.ACTIVE);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any())).thenReturn(provision(account, false));
        when(authIntentCookie.read(any())).thenReturn(clientIntent());
        when(clientSessionService.createHandoff(eq(42L), any(InstalledClient.class), eq(CHALLENGE), any(), any()))
                .thenReturn(Optional.of("code-1"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        assertThat(response.getRedirectedUrl()).isEqualTo(CALLBACK + "?code=code-1&state=state-1");
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        verify(jwtIssuer, never()).issue(any(), any(), any());
        verify(authIntentCookie).clear(any());
    }

    @Test
    void shouldEndAtTheCallbackWithAnErrorWhenTheClientAccountIsInactive() throws Exception {
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenReturn(provision(account(Account.Status.BLOCKED), false));
        when(authIntentCookie.read(any())).thenReturn(clientIntent());

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        assertThat(response.getRedirectedUrl()).isEqualTo(CALLBACK + "?error=account_inactive&state=state-1");
        verify(clientSessionService, never()).createHandoff(any(), any(), any(), any(), any());
    }

    @Test
    void shouldEndAtTheCallbackWithAnErrorWhenTheHandoffIsRefusedUnderTheAccountLock() throws Exception {
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenReturn(provision(account(Account.Status.ACTIVE), false));
        when(authIntentCookie.read(any())).thenReturn(clientIntent());
        when(clientSessionService.createHandoff(any(), any(), any(), any(), any()))
                .thenReturn(Optional.empty());

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        assertThat(response.getRedirectedUrl()).isEqualTo(CALLBACK + "?error=account_inactive&state=state-1");
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
    }

    @Test
    void shouldNeverRedirectToTheCallbackWhenItsRegistrationWasRemovedMidFlow() throws Exception {
        when(authIntentCookie.read(any())).thenReturn(clientIntent());

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler(List.of()).onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=client_not_registered");
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        verify(provisioningService, never()).resolveOrProvision(any(), any(), any(), any());
        verify(clientSessionService, never()).createHandoff(any(), any(), any(), any(), any());
        verify(jwtIssuer, never()).issue(any(), any(), any());
    }

    @Test
    void successHandlerDoesNotOwnTransactionSoHandledProvisioningErrorsCanRedirect() throws Exception {
        var method = HephaestusAuthSuccessHandler.class.getMethod(
                "onAuthenticationSuccess", HttpServletRequest.class, HttpServletResponse.class, Authentication.class);

        assertThat(method.getAnnotation(Transactional.class)).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"BLOCKED", "DELETING", "DELETED"})
    @ExtendWith(OutputCaptureExtension.class)
    void nonActiveAccountIsRefusedAtLoginWithNoCookie(Account.Status status, CapturedOutput output) throws Exception {
        Account account = account(status);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any())).thenReturn(provision(account, false));

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        verify(jwtIssuer, never()).issue(any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=account_inactive");
        // A refused login must NOT be audited as a successful LOGIN.
        verify(authEventWriter, never()).write(any());
        // The refusal leaves a server-side signal that names the account and its status, and nothing else.
        assertThat(output.getAll())
                .contains("auth.success: rejecting login for non-ACTIVE accountId=42 status=" + status)
                .doesNotContain("sub-1");
    }

    @Test
    void activeAccountMintsCookieAndRedirectsToValidatedReturnTo() throws Exception {
        Account account = account(Account.Status.ACTIVE);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any())).thenReturn(provision(account, false));
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.login(null, "/teams"));
        when(jwtIssuer.issue(any(), any(), any()))
                .thenReturn(new HephaestusJwtIssuer.Token("minted-jwt", UUID.randomUUID(), NOW.plusSeconds(900)));

        MockHttpServletResponse response = new MockHttpServletResponse();
        var request = githubRequest();
        request.setCookies(new Cookie("XSRF-TOKEN", "before-sign-in"));
        handler.onAuthenticationSuccess(request, response, oauthToken("sub-1"));

        var clearedCsrf = response.getCookie("XSRF-TOKEN");
        assertThat(clearedCsrf).isNotNull();
        assertThat(clearedCsrf.getMaxAge()).isZero();
        Cookie cookie = response.getCookie(COOKIE_NAME);
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEqualTo("minted-jwt");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getMaxAge()).isEqualTo(900);
        assertThat(response.getRedirectedUrl()).isEqualTo("/teams");

        // A successful (LOGIN-mode) authentication is audited as LOGIN/SUCCESS for the account.
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.LOGIN);
        assertThat(event.getValue().result()).isEqualTo(AuthEvent.Result.SUCCESS);
        assertThat(event.getValue().accountId()).isEqualTo(42L);
    }

    @Test
    void linkOutcomeIsAuditedAsIdentityedNotLogin() throws Exception {
        // A genuine new-identity link (provisioning reports identityLinked=true) is
        // IDENTITY_LINKED;
        // a LINK-mode re-affirm would report false and audit LOGIN instead (no phantom
        // IDENTITY_LINKED).
        Account account = account(Account.Status.ACTIVE);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any())).thenReturn(provision(account, true));
        when(jwtIssuer.issue(any(), any(), any()))
                .thenReturn(new HephaestusJwtIssuer.Token("minted-jwt", UUID.randomUUID(), NOW.plusSeconds(900)));

        handler.onAuthenticationSuccess(githubRequest(), new MockHttpServletResponse(), oauthToken("sub-1"));

        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.IDENTITY_LINKED);
        assertThat(event.getValue().result()).isEqualTo(AuthEvent.Result.SUCCESS);
    }

    @Test
    void figmaConfirmationIsBoundToTheLinkedRowWithoutASession() throws Exception {
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenReturn(provision(account(Account.Status.ACTIVE), true));
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.link(42L, "/settings"));
        when(identityLinkAuthentication.resolveAuthenticatedAccountId(any())).thenReturn(42L);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var user = new LinkedAccountPrincipal("stable-id", "Temporary handle");
        assertThat(user.toString()).doesNotContain("Temporary handle");
        handler.onAuthenticationSuccess(
                request, response, new OAuth2AuthenticationToken(user, user.getAuthorities(), "figma"));
        assertThat(response.getRedirectedUrl()).isEqualTo("/settings");
        verify(jwtIssuer, never()).issue(any(), any(), any());
        verify(authIntentCookie).writeConfirmation(response, 42L, 17L, "Temporary handle");
        assertThat(request.getSession(false)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"identity_processing_suppressed", "provider_already_linked", "identity_uncertain"})
    void refusedLinkShowsTheReasonWithoutIssuingASession(String code) throws Exception {
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.link(42L, "/settings"));
        when(identityLinkAuthentication.resolveAuthenticatedAccountId(any())).thenReturn(42L);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenThrow(new OAuth2AuthenticationException(code));
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("subject"));
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=" + code);
        verify(jwtIssuer, never()).issue(any(), any(), any());
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.IDENTITY_LINKED);
        assertThat(event.getValue().result()).isEqualTo(AuthEvent.Result.FAILURE);
        assertThat(event.getValue().accountId()).isEqualTo(42L);
        assertThat(event.getValue().failureReason()).isEqualTo(code);
    }

    @Test
    void linkModeAttachesTheIdentityWithoutMintingAFreshSession() throws Exception {
        Account account = account(Account.Status.ACTIVE);
        when(provisioningService.resolveOrProvision(any(), any(), any(), any())).thenReturn(provision(account, true));
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.link(42L, "/settings"));
        when(identityLinkAuthentication.resolveAuthenticatedAccountId(any())).thenReturn(42L);

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        // Linking is not a sign-in: no new cookie, so neither the session ceiling nor auth_time
        // moves.
        verify(jwtIssuer, never()).issue(any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/settings");
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.IDENTITY_LINKED);
        assertThat(event.getValue().result()).isEqualTo(AuthEvent.Result.SUCCESS);
    }

    @Test
    void linkModeIsRefusedWhenTheCallbackLandsOnADifferentAccount() throws Exception {
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.link(42L, "/settings"));
        when(identityLinkAuthentication.resolveAuthenticatedAccountId(any())).thenReturn(99L);

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        // The identity must never be attached to whichever session happens to hold the browser now.
        verify(provisioningService, never()).resolveOrProvision(any(), any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=link_requires_auth");
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.IDENTITY_LINKED);
        assertThat(event.getValue().result()).isEqualTo(AuthEvent.Result.FAILURE);
        assertThat(event.getValue().failureReason()).isEqualTo("link_requires_auth");
    }

    @Test
    void linkModeAsksForAFreshSignInWhenTheSessionIsStale() throws Exception {
        String onboarding = "/w/intro/onboarding?returnTo=%2Fw%2Fintro%2Factivity&step=accounts";
        when(authIntentCookie.read(any())).thenReturn(AuthIntentCookie.Intent.link(42L, onboarding));
        when(identityLinkAuthentication.resolveAuthenticatedAccountId(any()))
                .thenThrow(new StepUpRequiredException(Duration.ofMinutes(5)));

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("sub-1"));

        verify(provisioningService, never()).resolveOrProvision(any(), any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        var page = UriComponentsBuilder.fromUriString(Objects.requireNonNull(response.getRedirectedUrl()))
                .build();
        assertThat(page.getPath()).isEqualTo("/auth/error");
        assertThat(page.getQueryParams().getFirst("code")).isEqualTo("step_up_required");
        assertThat(URLDecoder.decode(
                        Objects.requireNonNull(page.getQueryParams().getFirst("returnTo")), StandardCharsets.UTF_8))
                .isEqualTo(onboarding);
    }

    @Test
    void identityAlreadyLinkedElsewhereRedirectsToAuthErrorWithoutCookie() throws Exception {
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenThrow(new AccountLinkConflictException("github", "5898705", 5L));

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("5898705"));

        verify(jwtIssuer, never()).issue(any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=identity_already_linked");
        verify(authEventWriter, never()).write(any());
    }

    @Test
    void linkOnlyProviderLoginRedirectsToAuthErrorWithoutCookie() throws Exception {
        when(provisioningService.resolveOrProvision(any(), any(), any(), any()))
                .thenThrow(new LinkOnlyProviderLoginException("slack"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken("U123"));

        verify(jwtIssuer, never()).issue(any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=link_requires_auth");
        verify(authEventWriter, never()).write(any());
    }

    @Test
    void nonOAuth2AuthenticationIsRejectedWithNoProvisioningAndNoCookie() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        var nonOauth = new UsernamePasswordAuthenticationToken(
                new User("u", "p", List.of(new SimpleGrantedAuthority("ROLE_USER"))),
                "p",
                List.of(new SimpleGrantedAuthority("ROLE_USER")));

        handler.onAuthenticationSuccess(githubRequest(), response, nonOauth);

        verify(provisioningService, never()).resolveOrProvision(any(), any(), any(), any());
        verify(jwtIssuer, never()).issue(any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=unexpected_auth_type");
    }

    @Test
    void blankSubjectIsRejectedBeforeProvisioning() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(githubRequest(), response, oauthToken(" "));

        verify(provisioningService, never()).resolveOrProvision(any(), any(), any(), any());
        assertThat(response.getCookie(COOKIE_NAME)).isNull();
        assertThat(response.getRedirectedUrl()).isEqualTo("/auth/error?code=no_subject");
    }

    private static Account account(Account.Status status) {
        Account account = AccountFixtures.withStatus("Logging-In User", status);
        account.setId(42L);
        return account;
    }

    private static AccountProvisioningService.ProvisionResult provision(Account account, boolean identityLinked) {
        return new AccountProvisioningService.ProvisionResult(account, identityLinked ? 17L : null);
    }

    private static MockHttpServletRequest githubRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/login/oauth2/code/github");
        return request;
    }

    private static OAuth2AuthenticationToken oauthToken(String subject) {
        OAuth2User principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", subject, "login", "octocat"), "id");
        return new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "github");
    }
}
