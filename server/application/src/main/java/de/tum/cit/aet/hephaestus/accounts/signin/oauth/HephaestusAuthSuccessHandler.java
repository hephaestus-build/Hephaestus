package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSignInRedirect;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.signin.stepup.StepUpRequiredException;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyRequiredException;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;

@ConditionalOnServerRole
@Component
public class HephaestusAuthSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private static final Logger log = LoggerFactory.getLogger(HephaestusAuthSuccessHandler.class);

    private final AccountProvisioningService provisioningService;
    private final ProviderBinding providerBinding;
    private final HephaestusJwtIssuer jwtIssuer;
    private final AuthIntentCookie authIntentCookie;
    private final AuthProperties authProperties;
    private final AuthEventLogger authEventLogger;
    private final IdentityAuthentication identityLinkAuthentication;
    private final ClientSessionService clientSessionService;
    private final InstalledClientRegistry installedClients;
    private final Clock clock;
    private final CsrfAuthenticationStrategy csrfAuthentication;

    // OAuth redirects target the SPA origin, which can differ from the API origin in development.
    private final String appBaseUrl;

    public HephaestusAuthSuccessHandler(
            AccountProvisioningService provisioningService,
            HephaestusJwtIssuer jwtIssuer,
            AuthIntentCookie authIntentCookie,
            AuthProperties authProperties,
            AuthEventLogger authEventLogger,
            IdentityAuthentication identityLinkAuthentication,
            ClientSessionService clientSessionService,
            InstalledClientRegistry installedClients,
            Clock clock,
            CsrfTokenRepository csrfTokens,
            ProviderBinding providerBinding,
            @Value("${hephaestus.webapp.url:}") String webappBaseUrl) {
        this.provisioningService = provisioningService;
        this.providerBinding = providerBinding;
        this.jwtIssuer = jwtIssuer;
        this.authIntentCookie = authIntentCookie;
        this.authProperties = authProperties;
        this.authEventLogger = authEventLogger;
        this.identityLinkAuthentication = identityLinkAuthentication;
        this.clientSessionService = clientSessionService;
        this.installedClients = installedClients;
        this.clock = clock;
        this.csrfAuthentication = new CsrfAuthenticationStrategy(csrfTokens);
        this.appBaseUrl = stripTrailingSlash(webappBaseUrl);
    }

    private static String stripTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException {
        AuthIntentCookie.Intent intent = authIntentCookie.read(request);
        authIntentCookie.clear(response);
        ClientCallback client = ClientCallback.of(intent, installedClients);

        if (!(authentication instanceof OAuth2AuthenticationToken token)) {
            log.error("auth.success: unexpected authentication type {}", authentication.getClass());
            refuse(request, response, client, "unexpected_auth_type");
            return;
        }
        OAuth2User principal = token.getPrincipal();
        String registrationId = token.getAuthorizedClientRegistrationId();
        String subject = principal.getName();
        if (subject == null || subject.isBlank()) {
            log.error("auth.success: principal has no subject (registrationId={})", registrationId);
            refuse(request, response, client, "no_subject");
            return;
        }
        if (client instanceof ClientCallback.Unregistered) {
            log.warn("auth.success: installed-client sign-in whose client is no longer registered");
            redirectToApp(request, response, "/auth/error?code=client_not_registered");
            return;
        }

        // The IdP round-trip can outlive — or be replaced by — the session that authorized the
        // linking,
        // so the authority to attach an identity is re-checked here rather than trusted from the
        // cookie
        // that carried the intent out.
        if (intent != null && intent.mode() == AuthIntentCookie.Intent.Mode.LINK) {
            Long linkingAccountId;
            try {
                linkingAccountId = identityLinkAuthentication.resolveAuthenticatedAccountId(request);
            } catch (PasskeyRequiredException e) {
                redirectToApp(request, response, "/settings#passkeys");
                return;
            } catch (StepUpRequiredException e) {
                // The intent is already cleared: recovery signs in again and starts a new, explicit
                // link.
                redirectToApp(request, response, AuthBeginController.stepUpRequiredPath(intent.returnTo()));
                return;
            }
            if (linkingAccountId == null || !linkingAccountId.equals(intent.linkingAccountId())) {
                authEventLogger
                        .event(AuthEvent.EventType.IDENTITY_LINKED, AuthEvent.Result.FAILURE)
                        .account(intent.linkingAccountId())
                        .actingAccount(linkingAccountId)
                        .failureReason("link_requires_auth")
                        .record();
                redirectToApp(request, response, "/auth/error?code=link_requires_auth");
                return;
            }
        }

        Completion completed;
        try {
            completed = providerBinding.provision(token, () -> {
                var result = provisioningService.resolveOrProvision(registrationId, subject, principal, intent);
                if (result.account().getStatus() != Account.Status.ACTIVE) {
                    log.warn(
                            "auth.success: rejecting login for non-ACTIVE accountId={} status={}",
                            result.account().getId(),
                            result.account().getStatus());
                    throw new OAuth2AuthenticationException("account_inactive");
                }
                long accountId = Objects.requireNonNull(result.account().getId());
                if (intent != null && intent.mode() == AuthIntentCookie.Intent.Mode.LINK)
                    return new Completion(result, null, null);
                Instant now = clock.instant();
                var deadline = now.plus(authProperties.sessionMaxLifetime());
                if (client instanceof ClientCallback.Registered registered) {
                    var handoff = clientSessionService
                            .createHandoff(
                                    accountId,
                                    registered.client(),
                                    registered.request().codeChallenge(),
                                    deadline,
                                    now)
                            .orElseThrow(() -> new OAuth2AuthenticationException("account_inactive"));
                    return new Completion(result, null, handoff);
                }
                return new Completion(
                        result, jwtIssuer.issue(accountId, TokenConstraints.session(deadline, now), request), null);
            });
        } catch (OAuth2AuthenticationException e) {
            String code = e.getError().getErrorCode();
            if ("account_inactive".equals(code) || "no_account".equals(code)) {
                refuse(request, response, client, code);
                return;
            }
            if (principal instanceof LinkedAccountPrincipal && ProviderBinding.PROVIDER_CHANGED.equals(code)) {
                refuse(request, response, client, "unknown_provider");
                return;
            }
            if (intent == null
                    || intent.mode() != AuthIntentCookie.Intent.Mode.LINK
                    || !("identity_processing_suppressed".equals(code)
                            || "provider_already_linked".equals(code)
                            || AccountProvisioningService.IDENTITY_UNCERTAIN.equals(code))) throw e;
            authEventLogger
                    .event(AuthEvent.EventType.IDENTITY_LINKED, AuthEvent.Result.FAILURE)
                    .account(intent.linkingAccountId())
                    .failureReason(code)
                    .record();
            refuse(request, response, client, code);
            return;
        } catch (LinkOnlyProviderLoginException e) {
            log.warn("auth.success: refused link-only provider login: registrationId={}", registrationId);
            refuse(request, response, client, "link_requires_auth");
            return;
        } catch (AccountLinkConflictException e) {
            log.warn("auth.success: refused link because the identity is already linked to another" + " account");
            refuse(request, response, client, "identity_already_linked");
            return;
        } catch (RuntimeException failure) {
            if (!(principal instanceof LinkedAccountPrincipal)) throw failure;
            log.error(
                    "auth.success: could not complete provider={} reason={}",
                    registrationId,
                    failure.getClass().getSimpleName());
            refuse(request, response, client, "connection_failed");
            return;
        }

        // Cookies and handoff codes reach the browser only after the provider transaction commits.
        var provisioned = completed.result();
        var account = provisioned.account();
        var issued = completed.cookie();
        if (issued != null) {
            setAccessCookie(
                    response,
                    issued.value(),
                    issued.expiresAt().getEpochSecond() - clock.instant().getEpochSecond());
            csrfAuthentication.onAuthentication(authentication, request, response);
        }

        // Audit the completed authentication, symmetric with AuthSessionService's LOGOUT.
        // IDENTITY_LINKED
        // only when a NEW identity was actually attached to an existing account (per the
        // provisioning
        // result); otherwise LOGIN. Audit writes are best-effort and never break the login — see
        // AuthEventLogger.
        authEventLogger
                .event(
                        provisioned.identityLinked() ? AuthEvent.EventType.IDENTITY_LINKED : AuthEvent.EventType.LOGIN,
                        AuthEvent.Result.SUCCESS)
                .account(account.getId())
                .record();

        if (client instanceof ClientCallback.Registered registered) {
            getRedirectStrategy()
                    .sendRedirect(
                            request,
                            response,
                            ClientSignInRedirect.success(
                                    registered.client().redirectUri(),
                                    Objects.requireNonNull(completed.handoff()),
                                    registered.request().state()));
            return;
        }
        if (provisioned.linkedIdentityId() != null && principal instanceof LinkedAccountPrincipal linked) {
            authIntentCookie.writeConfirmation(
                    response,
                    Objects.requireNonNull(account.getId()),
                    provisioned.linkedIdentityId(),
                    linked.confirmation);
        }
        String redirectTo = (intent != null) ? ReturnToValidator.safeOrFallback(intent.returnTo()) : "/";
        redirectToApp(request, response, redirectTo);
    }

    private record Completion(
            AccountProvisioningService.ProvisionResult result,
            HephaestusJwtIssuer.@Nullable Token cookie,
            @Nullable String handoff) {
        @Override
        public String toString() {
            return "Authentication completed";
        }
    }

    private void refuse(HttpServletRequest request, HttpServletResponse response, ClientCallback client, String code)
            throws IOException {
        if (client instanceof ClientCallback.Registered registered) {
            getRedirectStrategy()
                    .sendRedirect(
                            request,
                            response,
                            ClientSignInRedirect.error(
                                    registered.client().redirectUri(),
                                    code,
                                    registered.request().state()));
            return;
        }
        redirectToApp(request, response, "/auth/error?code=" + code);
    }

    // Only server-validated relative paths may be prefixed with the trusted app origin.
    private void redirectToApp(HttpServletRequest request, HttpServletResponse response, String path)
            throws IOException {
        getRedirectStrategy()
                .sendRedirect(
                        request,
                        response,
                        (appBaseUrl.isEmpty()
                                        ? ""
                                        : OrganizationContext.publicAddress(URI.create(appBaseUrl))
                                                .toString())
                                + path);
    }

    private void setAccessCookie(HttpServletResponse response, String jwt, long maxAgeSeconds) {
        Cookie cookie = new Cookie(authProperties.cookieName(), jwt);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath("/");
        cookie.setMaxAge((int) Math.max(0, maxAgeSeconds));
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }
}
