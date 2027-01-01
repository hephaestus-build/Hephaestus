package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates account locks, session revocation, and assurance-preserving token rotation. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class PasskeySessionService {
    private final AccountRepository accounts;
    private final SessionRevocation revocation;
    private final IssuedJwtRepository tokens;
    private final HephaestusJwtIssuer issuer;
    private final AuthSessionService sessions;
    private final Clock clock;
    private final AuthProperties properties;

    public HephaestusJwtIssuer.Token signIn(long accountId, HttpServletRequest request) {
        // Only a separate confirmation supplies passkey_time and clears recovery.
        Instant now = clock.instant();
        return issuer.issue(
                accountId, TokenConstraints.session(now.plus(properties.sessionMaxLifetime()), now), request);
    }

    public Account lock(Long accountId) {
        if (CurrentAccount.sessionIdOrNull() != null) {
            throw new PasskeyRequiredException();
        }
        revocation.lockAccount(accountId);
        if (tokens.findActive(CurrentAccount.requireJti(), clock.instant()).isEmpty()) {
            throw new PasskeyRequiredException();
        }
        Account account = accounts.findById(accountId).orElseThrow(PasskeyRequiredException::new);
        if (account.getStatus() != Account.Status.ACTIVE) {
            throw new PasskeyRequiredException();
        }
        return account;
    }

    public void rotate(
            Long accountId,
            @Nullable Instant passkeyTime,
            @Nullable String passkeyCredential,
            HttpServletRequest request,
            HttpServletResponse response,
            boolean all) {
        Instant ceiling = CurrentAccount.sessionExpiresAt();
        if (ceiling == null || !ceiling.isAfter(clock.instant())) {
            throw new PasskeyRequiredException();
        }
        if (all) {
            revocation.revokeAccount(accountId, IssuedJwt.RevokedReason.SELF_REVOKE, null, null);
        } else if (sessions.revokeBrowserSession(
                        accountId, CurrentAccount.requireJti(), IssuedJwt.RevokedReason.PASSKEY_STEP_UP)
                != 1) {
            throw new PasskeyRequiredException();
        }
        sessions.setCookie(
                response,
                issuer.issue(
                        accountId,
                        TokenConstraints.browserSession(
                                ceiling, CurrentAccount.authTime(), passkeyTime, passkeyCredential),
                        request));
    }

    public void revokeOthers(Long accountId) {
        revocation.revokeAccount(accountId, IssuedJwt.RevokedReason.SELF_REVOKE, CurrentAccount.requireJti(), null);
    }
}
