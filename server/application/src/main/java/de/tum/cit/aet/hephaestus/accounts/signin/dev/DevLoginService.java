package de.tum.cit.aet.hephaestus.accounts.signin.dev;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClient;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Passwordless dev/test sign-in. Resolves (or just-in-time creates) a local {@link Account} and mints
 * the <em>same</em> cookie-JWT the OAuth success path does ({@link HephaestusJwtIssuer#issue}, so the token is {@code issued_jwt}-backed and revocable like any
 * real session), letting local dev and live E2E authenticate without an OAuth IdP. Workspace access requires an explicit membership.
 *
 * <h2>Fail-closed in production</h2>
 * Gated by {@code hephaestus.auth.dev-login-enabled} (default {@code false} → the endpoint 404s, invisible).
 * Enabling it under the {@code prod} profile is a <strong>startup failure</strong> — a passwordless login
 * must be impossible to switch on in production (mirrors the blank-key guard of {@code SystemSecrets}).
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Dev sign-in mints an account-scoped session; not workspace-scoped")
public class DevLoginService {

    private static final Logger log = LoggerFactory.getLogger(DevLoginService.class);

    /** Scopes dev accounts; keeps repeat logins idempotent. */
    private static final String DEV_EMAIL_DOMAIN = "@dev.invalid";

    private final boolean enabled;
    private final AccountRepository accountRepository;
    private final HephaestusJwtIssuer jwtIssuer;
    private final ClientSessionService clientSessionService;
    private final Clock clock;
    private final Duration sessionMaxLifetime;

    public DevLoginService(
            AuthProperties authProperties,
            AccountRepository accountRepository,
            HephaestusJwtIssuer jwtIssuer,
            ClientSessionService clientSessionService,
            Clock clock,
            Environment environment) {
        this.enabled = authProperties.devLoginEnabled();
        this.accountRepository = accountRepository;
        this.jwtIssuer = jwtIssuer;
        this.clientSessionService = clientSessionService;
        this.clock = clock;
        this.sessionMaxLifetime = authProperties.sessionMaxLifetime();

        // acceptsProfiles (not a raw spring.profiles.active string-split) so the guard fires for every
        // activation that expands to prod. The same idiom guards JwtSigningKeyService / AuthSecurityConfig.
        if (enabled && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException(
                    "hephaestus.auth.dev-login-enabled must not be true under the 'prod' profile. "
                            + "A passwordless sign-in is fail-closed in production.");
        }
        if (enabled) {
            log.warn("auth.dev-login: PASSWORDLESS dev sign-in POST /auth/dev-login is ENABLED "
                    + "(hephaestus.auth.dev-login-enabled=true). For local dev / E2E only — NEVER on an "
                    + "internet-exposed deployment.");
        }
    }

    /** Whether the dev sign-in is operational; drives both the endpoint guard and SPA discovery. */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Resolve-or-create the dev account for {@code username} and mint a session token for it.
     *
     * @param username    stable key for the dev account (synthetic email {@code <username>@dev.invalid})
     * @param displayName optional human label; defaults to {@code username}
     * @param admin       when {@code true}, grant organization administration and, on the first host, instance administration
     * @param request     the inbound request, for issuer audit (IP / user-agent)
     * @return the minted cookie-JWT the caller sets via {@code AuthSessionService.setCookie}
     * @throws ResponseStatusException 404 when the dev sign-in is disabled (invisible)
     */
    @Transactional
    public HephaestusJwtIssuer.Token devLogin(
            String username, @Nullable String displayName, boolean admin, @Nullable HttpServletRequest request) {
        Account account = resolveAccount(username, displayName, admin);
        // Parity with the OAuth success path: stamp the same absolute session ceiling so a dev session
        // can't be silently kept alive past sessionMaxLifetime by the rolling refresh (OWASP absolute
        // timeout). Reuses the identical issuer seam, so the token stays issued_jwt-backed and revocable.
        Instant now = clock.instant();
        return jwtIssuer.issue(
                Objects.requireNonNull(account.getId()),
                TokenConstraints.session(now.plus(sessionMaxLifetime), now),
                request);
    }

    /**
     * An installed client's dev sign-in: the same account resolution, ending in the same PKCE-bound
     * handoff a federated client sign-in ends in, so local and E2E runs exercise the real exchange.
     *
     * @return the single-use handoff code for the client's callback; empty when the account may not sign in
     */
    @Transactional
    public Optional<String> devClientHandoff(
            String username, boolean admin, InstalledClient client, String codeChallenge) {
        Account account = resolveAccount(username, null, admin);
        Instant now = clock.instant();
        return clientSessionService.createHandoff(
                Objects.requireNonNull(account.getId()), client, codeChallenge, now.plus(sessionMaxLifetime), now);
    }

    private Account resolveAccount(String username, @Nullable String displayName, boolean admin) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String email = username.trim().toLowerCase(Locale.ROOT) + DEV_EMAIL_DOMAIN;
        accountRepository.lockContactEmail(email);
        Account account = accountRepository.findByPrimaryEmail(email).orElseGet(() -> {
            Account fresh = new Account(displayName != null && !displayName.isBlank() ? displayName : username);
            fresh.setPrimaryEmail(email);
            return fresh;
        });
        if (admin) {
            account.setOrganizationAdmin(true);
            if (OrganizationContext.current().orElseThrow().first()) {
                account.setAppRole(Account.AppRole.APP_ADMIN);
            }
        }
        if (account.getId() == null || admin) {
            account = accountRepository.save(account);
        }
        log.info("auth.dev-login: signed in dev account id={} admin={}", account.getId(), admin);
        return account;
    }
}
