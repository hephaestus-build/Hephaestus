package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.principal.HostScope;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpClientGrant;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpClientGrantRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues, rotates and ends installed-client sessions.
 *
 * <p>Lock order, everywhere: the account row ({@code FOR SHARE} here), then the {@code client_session}
 * row ({@code FOR UPDATE}), then {@code issued_jwt} rows. Account-wide revocation takes the account row
 * {@code FOR UPDATE} first ({@code SessionRevocation}), so it and every method here serialize without a
 * second authority the decoder would have to consult.
 *
 * <p>Methods that refuse after changing state (a burned code, a session ended for reuse) return empty
 * rather than throw, so the change commits with the refusal.
 */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Installed-client sessions are account-scoped, not workspace-scoped")
public class ClientSessionService {

    private static final Logger log = LoggerFactory.getLogger(ClientSessionService.class);

    /** A handoff code only has to survive the redirect back into the client and one request. */
    static final Duration HANDOFF_TTL = Duration.ofSeconds(60);

    private final ClientSessionRepository sessionRepository;
    private final ClientSignInHandoffRepository handoffRepository;
    private final IssuedJwtRepository issuedJwtRepository;
    private final AccountRepository accountRepository;
    private final InstalledClientRegistry registry;
    private final HephaestusJwtIssuer jwtIssuer;
    private final AuthEventLogger authEventLogger;
    private final McpClientGrantRepository grantRepository;
    private final Clock clock;
    private final PrivacyJournal journal;
    private final String hostAudience;
    private final AuthMetrics metrics;

    public ClientSessionService(
            ClientSessionRepository sessionRepository,
            ClientSignInHandoffRepository handoffRepository,
            IssuedJwtRepository issuedJwtRepository,
            AccountRepository accountRepository,
            InstalledClientRegistry registry,
            HephaestusJwtIssuer jwtIssuer,
            AuthEventLogger authEventLogger,
            McpClientGrantRepository grantRepository,
            Clock clock,
            PrivacyJournal journal,
            AuthProperties authProperties,
            AuthMetrics metrics) {
        this.sessionRepository = sessionRepository;
        this.handoffRepository = handoffRepository;
        this.issuedJwtRepository = issuedJwtRepository;
        this.accountRepository = accountRepository;
        this.registry = registry;
        this.jwtIssuer = jwtIssuer;
        this.authEventLogger = authEventLogger;
        this.grantRepository = grantRepository;
        this.clock = ControlledClock.operationalClock(clock);
        this.journal = journal;
        this.hostAudience = HostTokenValidators.audience(authProperties);
        this.metrics = metrics;
    }

    /** The tokens a client holds after a sign-in or a rotation; they travel only in a response body. */
    public record ClientTokens(
            String accessToken, Instant accessTokenExpiresAt, String refreshToken, Instant sessionExpiresAt) {
        @Override
        public String toString() {
            return "ClientTokens[accessToken=***, accessTokenExpiresAt=" + accessTokenExpiresAt
                    + ", refreshToken=***, sessionExpiresAt=" + sessionExpiresAt + "]";
        }
    }

    /**
     * Stores a single-use handoff for a sign-in that just completed and returns the code the callback
     * carries. The session deadline and {@code auth_time} are fixed here, at the sign-in, exactly as a
     * browser sign-in fixes them. Empty when the account may not sign in.
     */
    @Transactional
    public Optional<String> createHandoff(
            Long accountId, InstalledClient client, String codeChallenge, Instant sessionExpiresAt, Instant authTime) {
        return storeHandoff(accountId, client, codeChallenge, sessionExpiresAt, authTime, null);
    }

    /**
     * Stores the handoff of a sign-in or of an approved MCP client grant. The caller holds the account's
     * issuance lock when it approves a grant, so an account-wide revocation burns the code or runs after it.
     */
    @Transactional
    public Optional<String> createHandoff(
            Long accountId,
            InstalledClient client,
            String codeChallenge,
            Instant sessionExpiresAt,
            Instant authTime,
            @Nullable UUID mcpClientGrantId) {
        return storeHandoff(accountId, client, codeChallenge, sessionExpiresAt, authTime, mcpClientGrantId);
    }

    private Optional<String> storeHandoff(
            Long accountId,
            InstalledClient client,
            String codeChallenge,
            Instant sessionExpiresAt,
            Instant authTime,
            @Nullable UUID mcpClientGrantId) {
        // Joins the issuance serialization: an account-wide revocation that holds the account lock
        // burns every handoff it can see, so none may be inserted while it runs.
        if (!accountRepository.lockForIssuance(accountId)) {
            return Optional.empty();
        }
        String code = Pkce.newSecret();
        handoffRepository.save(new ClientSignInHandoff(
                Pkce.hash(code),
                accountId,
                client,
                codeChallenge,
                sessionExpiresAt,
                authTime,
                clock.instant().plus(HANDOFF_TTL),
                mcpClientGrantId));
        return Optional.of(code);
    }

    /**
     * Redeems a handoff code for a new session. The code is consumed before anything about the request
     * is checked, so a wrong verifier, client or callback burns it rather than leaving it open to guessing.
     */
    @Transactional
    public Optional<ClientTokens> exchange(
            String clientId,
            String redirectUri,
            String code,
            String codeVerifier,
            @Nullable HttpServletRequest request) {
        return exchange(clientId, redirectUri, code, codeVerifier, false, request);
    }

    /**
     * Redeems an MCP client's code at the MCP token endpoint, the only door for it: there the caller has
     * checked that the code's grant is for the requested resource.
     */
    @Transactional
    public Optional<ClientTokens> exchangeMcpCode(
            String clientId,
            String redirectUri,
            String code,
            String codeVerifier,
            @Nullable HttpServletRequest request) {
        return exchange(clientId, redirectUri, code, codeVerifier, true, request);
    }

    private Optional<ClientTokens> exchange(
            String clientId,
            String redirectUri,
            String code,
            String codeVerifier,
            boolean mcpDoor,
            @Nullable HttpServletRequest request) {
        Optional<InstalledClient> client = registry.find(clientId, redirectUri);
        String codeHash = Pkce.hash(code);
        Long accountId = handoffRepository.findAccountId(codeHash).orElse(null);
        if (accountId == null) {
            return Optional.empty();
        }
        boolean active = accountRepository.lockForIssuance(accountId);
        Instant now = clock.instant();
        // An MCP code's grant is locked before the code, in the order a console revoke takes: session, grant.
        UUID mcpGrantId = handoffRepository.findMcpClientGrantId(codeHash).orElse(null);
        UUID lockedSessionId = null;
        if (mcpGrantId != null) {
            lockedSessionId = grantRepository.findSessionId(mcpGrantId).orElse(null);
            if (lockedSessionId != null) {
                sessionRepository.lockById(lockedSessionId);
            }
            grantRepository.lockById(mcpGrantId);
        }
        if (handoffRepository.consume(codeHash, now) != 1) {
            if (mcpGrantId != null) {
                endReplayedGrant(accountId, mcpGrantId, lockedSessionId, now);
            }
            return Optional.empty();
        }
        ClientSignInHandoff handoff = handoffRepository.findById(codeHash).orElseThrow();
        if (!Pkce.verifies(codeVerifier, handoff.getCodeChallenge())) {
            log.warn("auth.client: handoff code redeemed with a verifier that does not match its challenge");
            return Optional.empty();
        }
        // A first-party client is checked against the registry; an MCP client's code names its grant, whose
        // client and redirect were checked against its metadata document when the code was approved.
        boolean mcp = handoff.getClientKind() == InstalledClientKind.MCP_CLIENT;
        if (mcp != mcpDoor) {
            log.warn("auth.client: handoff code redeemed at the token endpoint of the other client kind");
            return Optional.empty();
        }
        if ((!mcp && client.isEmpty())
                || !handoff.getClientId().equals(clientId)
                || !handoff.getRedirectUri().equals(redirectUri)) {
            log.warn("auth.client: handoff code redeemed by a client or callback it was not issued to");
            return Optional.empty();
        }
        if (!active || !now.isBefore(handoff.getSessionExpiresAt())) {
            return Optional.empty();
        }
        McpClientGrant grant = null;
        if (mcp) {
            UUID grantId = handoff.getMcpClientGrantId();
            grant = grantId == null ? null : grantRepository.findById(grantId).orElse(null);
            // A console revoke that won the grant lock leaves it REVOKED; the exchange never reactivates it.
            if (grant == null || grant.getStatus() != McpClientGrant.Status.APPROVED) {
                return Optional.empty();
            }
        }
        ClientSession session = sessionRepository.saveAndFlush(new ClientSession(
                UUID.randomUUID(),
                accountId,
                handoff.getClientKind(),
                handoff.getClientId(),
                handoff.getSessionExpiresAt(),
                handoff.getAuthTime(),
                null));
        if (grant != null) {
            grant.activate(session.getId(), now);
        }
        return Optional.of(issue(session, grant, request));
    }

    /** What a refresh did. Only {@link Issued} rotates the secret; {@link AccessOnly} and {@link Refused} do not. */
    sealed interface Refresh {
        record Issued(ClientTokens tokens) implements Refresh {}

        /**
         * The previous secret came again within its kind's grace: another instance of the same host rotated first.
         * It gets an access token of the session and no refresh secret, so the newest secret stays the only one.
         */
        record AccessOnly(String accessToken, Instant accessTokenExpiresAt, Instant sessionExpiresAt)
                implements Refresh {
            @Override
            public String toString() {
                return "AccessOnly[accessToken=***, accessTokenExpiresAt=" + accessTokenExpiresAt
                        + ", sessionExpiresAt=" + sessionExpiresAt + "]";
            }
        }

        /** The session has ended or never was this door's. Sign in again. */
        record Refused() implements Refresh {}
    }

    /**
     * Rotates a session: the presented secret's token is revoked and a new token and secret are issued,
     * both capped at the session deadline. Empty means the session has ended and the client must sign in again.
     *
     * <p>Rotation is strict. A secret that belongs to the session but was already rotated away means two
     * holders have the family; the whole session ends. A client whose refresh response was lost signs in
     * again. An editor host has a grace, see {@link #refreshHost}.
     *
     * <p>A session rotates at its own door: a first-party session ({@code mcpClientId} null) at
     * {@code /auth/client/refresh}, an MCP client session at the MCP token endpoint, presenting its client id
     * (OAuth 2.1 § 4.3.1). A session presented at the other door is refused without a change.
     */
    @Transactional
    public Optional<ClientTokens> refresh(
            String refreshToken, @Nullable String mcpClientId, @Nullable HttpServletRequest request) {
        return issued(rotate(
                refreshToken,
                mcpClientId == null ? InstalledClientKind.Door.FIRST_PARTY : InstalledClientKind.Door.MCP,
                mcpClientId,
                request));
    }

    /**
     * Rotates an editor-host session at {@code /host/session/refresh}. The previous secret within the kind's grace is
     * {@link Refresh.AccessOnly}: two instances of one host refreshed at once, and nothing rotates or ends. Every other
     * reuse ends the session.
     */
    @Transactional
    public Refresh refreshHost(String refreshToken, @Nullable HttpServletRequest request) {
        return rotate(refreshToken, InstalledClientKind.Door.EDITOR_HOST, null, request);
    }

    private static Optional<ClientTokens> issued(Refresh refresh) {
        return refresh instanceof Refresh.Issued issued ? Optional.of(issued.tokens()) : Optional.empty();
    }

    private Refresh rotate(
            String refreshToken,
            InstalledClientKind.Door door,
            @Nullable String mcpClientId,
            @Nullable HttpServletRequest request) {
        String presentedHash = Pkce.hash(refreshToken);
        ClientSession session = lockSessionOf(presentedHash).orElse(null);
        if (session == null
                || session.getRevokedAt() != null
                || !accountRepository.lockForIssuance(session.getAccountId())) {
            return new Refresh.Refused();
        }
        InstalledClientKind kind = session.getClientKind();
        boolean mcpSession = kind == InstalledClientKind.MCP_CLIENT;
        if (kind.door() != door || (mcpClientId != null && !mcpClientId.equals(session.getClientId()))) {
            return new Refresh.Refused();
        }
        Instant now = clock.instant();
        if (!now.isBefore(session.getSessionExpiresAt())) {
            if (mcpSession) {
                // An MCP grant that went unused until its deadline lapsed; it was not revoked.
                grantRepository.findActiveBySession(session.getId()).ifPresent(grant -> grant.expire(now));
            }
            end(session.getId(), IssuedJwt.RevokedReason.LOGOUT, now);
            return new Refresh.Refused();
        }
        if (issuedJwtRepository.rotate(presentedHash, session.getId(), now) != 1) {
            // Within the kind's grace only the secret rotated away last is a second window of the same holder.
            if (!kind.refreshGrace().isZero()
                    && session.isPreviousSecret(presentedHash, now.minus(kind.refreshGrace()))) {
                metrics.recordClientRotationGrace(kind);
                HephaestusJwtIssuer.Token access = jwtIssuer.issueForClientSession(
                        session.getAccountId(), constraints(session, null), null, request);
                recordRefresh(session);
                return new Refresh.AccessOnly(access.value(), access.expiresAt(), session.getSessionExpiresAt());
            }
            // Two holders have the family: the session ends, and with it the MCP grant that it holds.
            McpClientGrant reused = mcpSession
                    ? grantRepository.findActiveBySession(session.getId()).orElse(null)
                    : null;
            endAndRecord(session.getAccountId(), session.getId(), IssuedJwt.RevokedReason.REFRESH_REUSE, now);
            var reuse = authEventLogger
                    .event(AuthEvent.EventType.JWT_REVOKED, AuthEvent.Result.FAILURE)
                    .account(session.getAccountId())
                    .failureReason("client_refresh_reuse");
            if (reused != null) {
                reuse.workspace(reused.getWorkspaceId()).details("{\"mcpClientGrantId\":\"" + reused.getId() + "\"}");
            }
            reuse.record();
            log.warn("auth.client: rotated refresh secret presented again; session ended");
            return new Refresh.Refused();
        }
        McpClientGrant grant = null;
        if (mcpSession) {
            grant = grantRepository.findActiveBySession(session.getId()).orElse(null);
            if (grant == null) {
                end(session.getId(), IssuedJwt.RevokedReason.LOGOUT, now);
                return new Refresh.Refused();
            }
            grantRepository.markUsed(grant.getWorkspaceId(), grant.getId(), now, now);
            session.extendTo(now.plus(McpClientGrant.IDLE_LAPSE));
        } else if (kind.isEditorHost()) {
            session.extendTo(hostDeadline(kind, now, session.getAuthTime()));
        }
        if (!kind.refreshGrace().isZero()) {
            // The access tokens of the grace answers end with the secret generation that they came from.
            issuedJwtRepository.revokeAccessOnly(session.getId(), now);
            // Under the session lock: the secret that this rotation replaced is the one that the grace admits.
            session.recordRotation(presentedHash, now);
        }
        ClientTokens tokens = issue(session, grant, request);
        recordRefresh(session);
        return new Refresh.Issued(tokens);
    }

    private void recordRefresh(ClientSession session) {
        authEventLogger
                .event(AuthEvent.EventType.TOKEN_REFRESH, AuthEvent.Result.SUCCESS)
                .account(session.getAccountId())
                .record();
    }

    /** An editor host's session ends {@code idleLapse} after its last use, and never later than its absolute end. */
    private static Instant hostDeadline(InstalledClientKind kind, Instant now, Instant authTime) {
        Instant idle = now.plus(kind.idleLapse());
        Instant absolute = authTime.plus(kind.absoluteLifetime());
        return idle.isBefore(absolute) ? idle : absolute;
    }

    /**
     * Opens the session of an approved editor-host pairing (ADR 0175): one person on one install, for every team they
     * belong to. The caller holds the pairing row; the account's issuance lock is taken here. Empty when the account
     * may not sign in.
     */
    @Transactional
    public Optional<ClientTokens> openHostSession(
            long accountId, InstalledClientKind kind, String deviceLabel, @Nullable HttpServletRequest request) {
        if (!kind.isEditorHost()) {
            throw new IllegalArgumentException(kind + " is not an editor host");
        }
        if (!accountRepository.lockForIssuance(accountId)) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        ClientSession session = sessionRepository.saveAndFlush(new ClientSession(
                UUID.randomUUID(), accountId, kind, kind.name(), hostDeadline(kind, now, now), now, deviceLabel));
        return Optional.of(issue(session, null, request));
    }

    /** As {@link #logout}, for an editor-host session only: a secret of another kind ends nothing. */
    @Transactional
    public void logoutHost(String refreshToken) {
        lockSessionOf(Pkce.hash(refreshToken))
                .filter(session -> session.getClientKind().isEditorHost())
                .ifPresent(session -> endLoggedOut(session));
    }

    private void endLoggedOut(ClientSession session) {
        if (endAndRecord(session.getAccountId(), session.getId(), IssuedJwt.RevokedReason.LOGOUT, clock.instant())) {
            authEventLogger
                    .event(AuthEvent.EventType.LOGOUT, AuthEvent.Result.SUCCESS)
                    .account(session.getAccountId())
                    .record();
        }
    }

    /**
     * Ends the session a refresh secret belongs to, current or rotated away: a client may have queued its
     * sign-out before a refresh whose answer it never saw. Unknown secrets are ignored so the call
     * reveals nothing, and so is an editor host's secret: that kind signs out at its own door.
     */
    @Transactional
    public void logout(String refreshToken) {
        lockSessionOf(Pkce.hash(refreshToken))
                .filter(session -> !session.getClientKind().isEditorHost())
                .ifPresent(this::endLoggedOut);
    }

    /** Whether {@code accountId} signed in this installed-client session, live or ended. */
    @Transactional(readOnly = true)
    public boolean isSessionOf(Long accountId, UUID sessionId) {
        return sessionRepository
                .findById(sessionId)
                .map(session -> session.getAccountId().equals(accountId))
                .orElse(false);
    }

    /** Whether the installed-client session is one of an editor host. */
    @Transactional(readOnly = true)
    public boolean isEditorHostSession(UUID sessionId) {
        return sessionRepository
                .findById(sessionId)
                .map(session -> session.getClientKind().isEditorHost())
                .orElse(false);
    }

    /**
     * Ends one session of {@code accountId}: signing out with a client-session access token, or signing it
     * out by its id from the session list.
     *
     * @return whether a live session was ended
     */
    @Transactional
    public boolean endSession(Long accountId, UUID sessionId, IssuedJwt.RevokedReason reason) {
        accountRepository.lockStatusForShare(accountId);
        ClientSession session = sessionRepository.lockById(sessionId).orElse(null);
        if (session == null || !session.getAccountId().equals(accountId)) {
            return false;
        }
        return endAndRecord(accountId, sessionId, reason, clock.instant());
    }

    public enum GrantRevocation {
        REVOKED,
        ALREADY_REVOKED,
        NOT_FOUND
    }

    /** Revokes the grant and its current session in account, session, grant order. */
    @Transactional
    public GrantRevocation revokeMcpGrant(Long accountId, UUID grantId) {
        accountRepository.lockStatusForShare(accountId);
        Instant now = clock.instant();
        UUID sessionId = grantRepository.findSessionId(grantId).orElse(null);
        if (sessionId != null) sessionRepository.lockById(sessionId);
        if (grantRepository.lockById(grantId).isEmpty()) return GrantRevocation.NOT_FOUND;

        handoffRepository.consumeForGrant(grantId, now);
        boolean revoked = grantRepository.revokeIfOpen(grantId, now) == 1;
        endLockedSession(grantId, sessionId, IssuedJwt.RevokedReason.ADMIN_REVOKE, now);
        if (revoked) {
            recordGrantEnd(accountId, grantId, now);
            return GrantRevocation.REVOKED;
        }
        return journal.confirmIfRecorded(
                        null,
                        PrivacyJournalKind.SESSION_REVOKED,
                        Map.of("accountId", accountId, "target", "MCP_GRANT", "grantId", grantId))
                ? GrantRevocation.ALREADY_REVOKED
                : GrantRevocation.NOT_FOUND;
    }

    /** Sessions that can still refresh, including those whose access token lapsed while the client sat idle. */
    @Transactional(readOnly = true)
    public List<ClientSession> liveSessions(Long accountId) {
        return sessionRepository.findLiveByAccountId(accountId, clock.instant());
    }

    /**
     * Locks the session a refresh secret was issued to, taking the account lock first. The ids are read
     * as scalars so the locked read is the first time this transaction loads the session row.
     */
    private Optional<ClientSession> lockSessionOf(String refreshTokenHash) {
        UUID sessionId = issuedJwtRepository
                .findSessionIdByRefreshTokenHash(refreshTokenHash)
                .orElse(null);
        if (sessionId == null) {
            return Optional.empty();
        }
        Long accountId = sessionRepository.findAccountId(sessionId).orElse(null);
        if (accountId == null) {
            return Optional.empty();
        }
        accountRepository.lockStatusForShare(accountId);
        return sessionRepository.lockById(sessionId);
    }

    /**
     * The session kind shapes the token: an MCP client session's token names only its grant's resource, and an
     * editor host's names only the host audience, with the kind's scopes.
     */
    private ClientTokens issue(
            ClientSession session, @Nullable McpClientGrant grant, @Nullable HttpServletRequest request) {
        String refreshToken = Pkce.newSecret();
        HephaestusJwtIssuer.Token token = jwtIssuer.issueForClientSession(
                session.getAccountId(), constraints(session, grant), Pkce.hash(refreshToken), request);
        return new ClientTokens(token.value(), token.expiresAt(), refreshToken, session.getSessionExpiresAt());
    }

    private TokenConstraints constraints(ClientSession session, @Nullable McpClientGrant grant) {
        InstalledClientKind kind = session.getClientKind();
        return grant != null
                ? TokenConstraints.scopedClientSession(
                        session.getId(),
                        session.getSessionExpiresAt(),
                        session.getAuthTime(),
                        new TokenConstraints.ScopedAudience(grant.getResource(), grant.getScopes()))
                : kind.isEditorHost()
                        ? TokenConstraints.scopedClientSession(
                                session.getId(),
                                session.getSessionExpiresAt(),
                                session.getAuthTime(),
                                new TokenConstraints.ScopedAudience(
                                        hostAudience,
                                        kind.scopes().stream()
                                                .map(HostScope::value)
                                                .collect(Collectors.joining(" "))))
                        : TokenConstraints.clientSession(
                                session.getId(), session.getSessionExpiresAt(), session.getAuthTime());
    }

    /**
     * A used MCP code came back, so two parties hold it: the grant and the session the code issued end
     * (OAuth 2.1 § 4.1.2). The caller holds the grant lock.
     */
    private void endReplayedGrant(Long accountId, UUID grantId, @Nullable UUID lockedSessionId, Instant now) {
        if (grantRepository.revokeIfOpen(grantId, now) == 1) {
            recordGrantEnd(accountId, grantId, now);
            log.warn("auth.client: a used MCP authorization code was presented again; its grant ended");
        }
        endLockedSession(grantId, lockedSessionId, IssuedJwt.RevokedReason.CODE_REUSE, now);
    }

    /**
     * Ends the grant's session if this transaction locked it before the grant. A session that an exchange
     * linked after the link was read is not locked here, because its lock comes before the grant's. It needs
     * no lock: its grant is revoked, and every MCP call and every refresh requires an active grant, so its
     * tokens stop working at once and the row ends at its deadline.
     */
    private void endLockedSession(
            UUID grantId, @Nullable UUID lockedSessionId, IssuedJwt.RevokedReason reason, Instant now) {
        if (lockedSessionId != null
                && lockedSessionId.equals(grantRepository.findSessionId(grantId).orElse(null))) {
            end(lockedSessionId, reason, now);
        }
    }

    private void recordGrantEnd(Long accountId, UUID grantId, Instant now) {
        journal.record(
                PrivacyJournalKind.SESSION_REVOKED,
                Map.of("accountId", accountId, "through", now, "target", "MCP_GRANT", "grantId", grantId));
    }

    private boolean endAndRecord(Long accountId, UUID sessionId, IssuedJwt.RevokedReason reason, Instant now) {
        boolean ended = end(sessionId, reason, now);
        if (ended) {
            journal.record(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of("accountId", accountId, "through", now, "target", "SESSION", "sessionId", sessionId));
        } else {
            journal.confirmPending(
                    PrivacyJournalKind.SESSION_REVOKED,
                    Map.of("accountId", accountId, "target", "SESSION", "sessionId", sessionId));
        }
        return ended;
    }

    /** Ends a session whose row lock the caller holds, and revokes every token of its family. */
    private boolean end(UUID sessionId, IssuedJwt.RevokedReason reason, Instant now) {
        boolean ended = sessionRepository.end(sessionId, now, reason) == 1;
        issuedJwtRepository.revokeSession(sessionId, now, reason);
        grantRepository.revokeBySession(sessionId, now);
        return ended;
    }
}
