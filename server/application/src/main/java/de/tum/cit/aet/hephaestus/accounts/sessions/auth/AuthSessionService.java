package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSession;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.ClientSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt.RevokedReason;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Owns session rotation, revocation, and access-token cookies. */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Session lifecycle is account-scoped, not workspace-scoped")
public class AuthSessionService {

    private static final Logger log = LoggerFactory.getLogger(AuthSessionService.class);

    // Reissue covers concurrent refresh responses. A later renewal must evict a successor that another holder obtained
    // first.
    private static final Duration SUCCESSOR_REISSUE_WINDOW = Duration.ofSeconds(30);

    private final PrivacyJournal journal;
    private final IssuedJwtRepository issuedJwtRepository;
    private final AccountRepository accountRepository;
    private final HephaestusJwtIssuer jwtIssuer;
    private final AuthEventLogger authEventLogger;
    private final ClientSessionService clientSessionService;
    private final SessionRevocation sessionRevocation;
    private final AuthProperties properties;
    private final Clock clock;
    private final AuthMetrics metrics;

    public AuthSessionService(
            IssuedJwtRepository issuedJwtRepository,
            AccountRepository accountRepository,
            HephaestusJwtIssuer jwtIssuer,
            AuthEventLogger authEventLogger,
            ClientSessionService clientSessionService,
            SessionRevocation sessionRevocation,
            AuthProperties properties,
            Clock clock,
            AuthMetrics metrics,
            PrivacyJournal journal) {
        this.journal = journal;
        this.issuedJwtRepository = issuedJwtRepository;
        this.accountRepository = accountRepository;
        this.jwtIssuer = jwtIssuer;
        this.authEventLogger = authEventLogger;
        this.clientSessionService = clientSessionService;
        this.sessionRevocation = sessionRevocation;
        this.properties = properties;
        this.clock = ControlledClock.operationalClock(clock);
        this.metrics = metrics;
    }

    /**
     * Ends the presenting session. A browser token is revoked and its cookie cleared; an installed-client
     * token ({@code sessionId} present) ends its whole session.
     */
    @Transactional
    public void logout(Long accountId, UUID jti, @Nullable UUID sessionId, HttpServletResponse response) {
        if (sessionId != null) {
            clientSessionService.endSession(accountId, sessionId, IssuedJwt.RevokedReason.LOGOUT);
        } else {
            revokeBrowserChain(accountId, jti, RevokedReason.LOGOUT);
        }
        authEventLogger
                .event(AuthEvent.EventType.LOGOUT, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .record();
        if (sessionId == null) {
            clearCookie(response);
        }
    }

    /**
     * Issues a successor of the presenting token and returns false when the session must end. The
     * presenting token stays valid until the successor's first use, so a response that never reaches the
     * browser costs nothing: the next refresh reissues its unused successor within the response window,
     * or replaces it afterward. The web
     * app serializes cookie changes across tabs when Web Locks are available. See
     * {@code docs/auth-architecture.md} § Browser session coordination.
     */
    @Transactional
    public boolean refresh(
            Long accountId,
            UUID jti,
            TokenConstraints context,
            HttpServletRequest request,
            HttpServletResponse response) {
        Instant sessionExpiresAt = context.sessionExpiresAt();
        Timer.Sample sample = metrics.startRefreshTimer();
        try {
            // The account lock comes before the token row, the order every issuance and revocation uses,
            // so an account-wide revocation either sees the rotated token or this refresh sees it.
            if (!accountRepository.lockForIssuance(accountId)) {
                revokeBrowserTokenAndSuccessor(accountId, jti, RevokedReason.ACCOUNT_INACTIVE);
                metrics.recordRefreshResult(AuthMetrics.RefreshResult.INACTIVE);
                clearCookie(response);
                return false;
            }
            issuedJwtRepository.lockForRotation(jti);
            Instant now = clock.instant();
            // A successor's first use retired this token after its request was admitted. The browser already
            // holds that successor, so this response must not write a cookie over it.
            if (issuedJwtRepository.findActive(jti, now).isEmpty()) {
                metrics.recordRefreshResult(AuthMetrics.RefreshResult.NOOP);
                return true;
            }
            if (sessionExpiresAt == null || !now.isBefore(sessionExpiresAt)) {
                revokeBrowserTokenAndSuccessor(accountId, jti, RevokedReason.LOGOUT);
                metrics.recordRefreshResult(AuthMetrics.RefreshResult.NOOP);
                clearCookie(response);
                return false;
            }
            TokenConstraints constraints = TokenConstraints.browserSession(
                    sessionExpiresAt, context.authTime(), context.passkeyTime(), context.passkeyCredential());
            IssuedJwt unused =
                    issuedJwtRepository.findUnusedSuccessor(accountId, jti).orElse(null);
            Instant firstRefreshAt = issuedJwtRepository
                    .findFirstSuccessorIssuedAt(accountId, jti)
                    .orElse(now);
            boolean reissue = unused != null
                    && unused.getExpiresAt().isAfter(now)
                    && now.isBefore(firstRefreshAt.plus(SUCCESSOR_REISSUE_WINDOW));
            if (unused != null && !reissue) {
                issuedJwtRepository.revokeUnusedSuccessors(accountId, jti, now, RevokedReason.SUPERSEDED);
            }
            HephaestusJwtIssuer.Token token = reissue
                    ? jwtIssuer.resignSuccessor(accountId, Objects.requireNonNull(unused), constraints)
                    : jwtIssuer.issueSuccessor(accountId, constraints, jti, request);
            authEventLogger
                    .event(AuthEvent.EventType.TOKEN_REFRESH, AuthEvent.Result.SUCCESS)
                    .account(accountId)
                    .details(
                            unused == null
                                    ? null
                                    : reissue
                                            ? "{\"reason\":\"SUCCESSOR_REISSUED\"}"
                                            : "{\"reason\":\"SUCCESSOR_UNUSED_REPLACED\"}")
                    .record();
            setCookie(response, token);
            metrics.recordRefreshResult(AuthMetrics.RefreshResult.SUCCESS);
            return true;
        } catch (RuntimeException e) {
            metrics.recordRefreshResult(AuthMetrics.RefreshResult.ERROR);
            throw e;
        } finally {
            metrics.stopRefreshTimer(sample);
        }
    }

    /** Write a freshly-minted token to the {@code __Host-} access cookie. */
    public void setCookie(HttpServletResponse response, HephaestusJwtIssuer.Token token) {
        long maxAge = token.expiresAt().getEpochSecond() - clock.instant().getEpochSecond();
        Cookie cookie = new Cookie(properties.cookieName(), token.value());
        cookie.setHttpOnly(true);
        cookie.setSecure(properties.cookieSecure());
        cookie.setPath("/");
        cookie.setMaxAge((int) Math.max(0, maxAge));
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }

    /**
     * One signed-in place in the session list: a browser session shown by its current token, or an
     * installed-client session shown once by its current token with the session's deadline, even while its
     * access token has lapsed.
     *
     * @param sessionId  the id that stays while the session's tokens rotate: the installed-client session, or
     *                   the browser session
     * @param clientKind the installed client, or null for a browser session
     * @param deviceLabel what the person calls an editor-host install, or null
     */
    public record SessionEntry(
            UUID jti,
            @Nullable Instant issuedAt,
            Instant expiresAt,
            @Nullable String userAgent,
            @Nullable String ip,
            UUID sessionId,
            @Nullable InstalledClientKind clientKind,
            @Nullable String deviceLabel) {}

    /** Every signed-in place of an account: active browser tokens and live installed-client sessions. */
    @Transactional(readOnly = true)
    public List<SessionEntry> activeSessions(Long accountId) {
        List<SessionEntry> entries = new ArrayList<>();
        List<IssuedJwt> active = issuedJwtRepository.findActiveByAccountId(accountId, clock.instant());
        Set<UUID> activeJtis = active.stream().map(IssuedJwt::getJti).collect(Collectors.toSet());
        for (IssuedJwt token : active) {
            // An unused successor is the same browser as its live predecessor, which the browser still holds.
            if (token.getSessionId() == null && !activeJtis.contains(token.getPredecessorJti())) {
                entries.add(new SessionEntry(
                        token.getJti(),
                        token.getIssuedAt(),
                        token.getExpiresAt(),
                        token.getUserAgent(),
                        token.getIpInet(),
                        Objects.requireNonNull(token.getBrowserSessionId()),
                        null,
                        null));
            }
        }
        Map<UUID, ClientSession> live = clientSessionService.liveSessions(accountId).stream()
                .collect(Collectors.toMap(ClientSession::getId, Function.identity()));
        if (!live.isEmpty()) {
            for (IssuedJwt token : issuedJwtRepository.findCurrentBySessionIds(live.keySet())) {
                ClientSession session = live.get(token.getSessionId());
                if (session != null) {
                    entries.add(new SessionEntry(
                            token.getJti(),
                            token.getIssuedAt(),
                            session.getSessionExpiresAt(),
                            token.getUserAgent(),
                            token.getIpInet(),
                            session.getId(),
                            session.getClientKind(),
                            session.getDeviceLabel()));
                }
            }
        }
        return entries;
    }

    /**
     * Signs out one session of {@code accountId} by the id the session list shows: an installed-client session
     * ends with every token it rotated through, and a browser session with every token of its sign-in. An id that
     * is not one of the account's sessions is not found, whoever it belongs to.
     */
    @Transactional
    public void revokeSession(Long accountId, UUID sessionId) {
        boolean revoked;
        if (clientSessionService.isSessionOf(accountId, sessionId)) {
            revoked = clientSessionService.endSession(accountId, sessionId, RevokedReason.SELF_REVOKE);
            // A retry of a revoke that already ended the session ends nothing, so it keeps a newer approval.
            if (revoked && clientSessionService.isEditorHostSession(sessionId)) {
                // The pairing that the person approved for another install must not outlive the sign-out of this one.
                sessionRevocation.refuseApprovedPairings(accountId);
            }
        } else if (issuedJwtRepository.existsByAccountIdAndBrowserSessionId(accountId, sessionId)) {
            revoked = endBrowserSession(accountId, sessionId, RevokedReason.SELF_REVOKE) > 0;
        } else {
            throw new EntityNotFoundException("Session", sessionId.toString());
        }
        // Every answered revoke leaves its row: a retry that finds the session already ended says so.
        auditRevocation(
                accountId,
                revoked ? "{\"reason\":\"SELF_REVOKE\"}" : "{\"reason\":\"SELF_REVOKE\",\"alreadyEnded\":true}");
    }

    /** Stages the audit row in the sign-out's transaction, so a sign-out that cannot be audited ends no session. */
    private void auditRevocation(Long accountId, String details) {
        boolean staged = authEventLogger
                .event(AuthEvent.EventType.JWT_REVOKED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .actingAccount(accountId)
                .details(details)
                .recordNowInCurrentTransaction();
        if (!staged) {
            // The writer logged the database error. This line says what the person was refused; it names no session.
            log.error(
                    "auth.session: sign-out refused because its audit row could not be written; accountId={}",
                    accountId);
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        }
    }

    private int endBrowserSession(Long accountId, UUID browserSessionId, RevokedReason reason) {
        // Stop issuance and first use, so no successor of this session is minted while it ends.
        accountRepository.lockStatusForUpdate(accountId);
        Instant now = clock.instant();
        int revoked = issuedJwtRepository.revokeBrowserSession(accountId, browserSessionId, now, reason);
        if (revoked > 0) {
            journal.record(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of(
                            "accountId",
                            accountId,
                            "through",
                            now,
                            "target",
                            "BROWSER_SESSION",
                            "browserSessionId",
                            browserSessionId));
        } else {
            journal.confirmPending(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of("accountId", accountId, "target", "BROWSER_SESSION", "browserSessionId", browserSessionId));
        }
        return revoked;
    }

    /**
     * Sign out everywhere except the presenting session: its browser token, or its whole installed-client
     * session when it presents one ({@code currentSessionId}).
     */
    @Transactional
    public void revokeAllExcept(Long accountId, UUID currentJti, @Nullable UUID currentSessionId) {
        int revoked = sessionRevocation.revokeAccount(
                accountId,
                RevokedReason.SIGN_OUT_EVERYWHERE,
                currentSessionId == null ? currentJti : null,
                currentSessionId);
        auditRevocation(accountId, "{\"reason\":\"SIGN_OUT_EVERYWHERE\",\"count\":" + revoked + "}");
    }

    /** Ends an owned browser chain, including when a passkey replaces its current token. */
    @Transactional
    public int revokeBrowserSession(Long accountId, UUID jti, RevokedReason reason) {
        return revokeBrowserChain(accountId, jti, reason);
    }

    private int revokeBrowserTokenAndSuccessor(Long accountId, UUID jti, RevokedReason reason) {
        accountRepository.lockForIssuance(accountId);
        Instant now = clock.instant();
        int revoked = issuedJwtRepository.revokeOwned(jti, accountId, now, reason);
        if (revoked == 1) {
            issuedJwtRepository.revokeUnusedSuccessors(accountId, jti, now, reason);
        }
        return revoked;
    }

    private int revokeBrowserChain(Long accountId, UUID jti, RevokedReason reason) {
        // Stop issuance and first use while following retained links, including an already retired root.
        accountRepository.lockStatusForUpdate(accountId);
        Instant now = clock.instant();
        int revoked = issuedJwtRepository.revokeOwned(jti, accountId, now, reason);
        int descendants = issuedJwtRepository.revokeBrowserDescendants(accountId, jti, now, reason.name());
        if (revoked > 0 || descendants > 0) {
            journal.record(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of("accountId", accountId, "through", now, "target", "TOKEN", "tokenId", jti));
        } else {
            journal.confirmPending(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of("accountId", accountId, "target", "TOKEN", "tokenId", jti));
        }
        return revoked;
    }

    public void clearCookie(HttpServletResponse response) {
        Cookie cookie = new Cookie(properties.cookieName(), "");
        cookie.setHttpOnly(true);
        cookie.setSecure(properties.cookieSecure());
        cookie.setPath("/");
        cookie.setMaxAge(0);
        cookie.setAttribute("SameSite", "Lax");
        response.addCookie(cookie);
    }
}
