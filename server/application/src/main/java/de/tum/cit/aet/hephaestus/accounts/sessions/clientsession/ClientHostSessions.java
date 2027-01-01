package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.RevocationAwareJwtDecoder;
import de.tum.cit.aet.hephaestus.accounts.sessions.spi.HostSessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The editor-host side of the installed-client store (ADR 0175). The token decoder is the revocation-aware decoder
 * with the host audience, so a token of a session that ended is refused by the same {@code issued_jwt} check as every
 * other client token. The session is read again here: it must still be live and of an editor-host kind.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Installed-client sessions are account-scoped, not workspace-scoped")
class ClientHostSessions implements HostSessions {

    private final ClientSessionService sessionService;
    private final ClientSessionRepository sessions;
    private final JwtDecoder decoder;
    private final Clock clock;

    ClientHostSessions(
            ClientSessionService sessionService,
            ClientSessionRepository sessions,
            RevocationAwareJwtDecoder webAppDecoder,
            AuthProperties properties,
            Clock clock) {
        this.sessionService = sessionService;
        this.sessions = sessions;
        this.decoder = webAppDecoder.forAudience(HostTokenValidators.hostAudience(properties));
        this.clock = ControlledClock.operationalClock(clock);
    }

    @Override
    public Optional<Tokens> open(
            long accountId, InstalledClientKind kind, String deviceLabel, @Nullable HttpServletRequest request) {
        return sessionService
                .openHostSession(accountId, kind, deviceLabel, request)
                .map(tokens -> new Tokens(
                        tokens.accessToken(),
                        tokens.accessTokenExpiresAt(),
                        tokens.refreshToken(),
                        tokens.sessionExpiresAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Verified> verify(String bearer) {
        Jwt jwt;
        try {
            jwt = decoder.decode(bearer);
        } catch (BadJwtException refused) {
            // A bad token only. A failed revocation or key lookup propagates: a host must not drop its session for it.
            return Optional.empty();
        }
        UUID sessionId;
        long accountId;
        try {
            sessionId = UUID.fromString(jwt.getClaimAsString("sid"));
            accountId = Long.parseLong(jwt.getSubject());
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
        if (!(jwt.getClaims().get("scope") instanceof String scope)) return Optional.empty();
        var claimed = List.of(scope.split(" +"));
        return sessions.findById(sessionId)
                .filter(session -> session.getAccountId() == accountId
                        && session.getRevokedAt() == null
                        && session.getSessionExpiresAt().isAfter(clock.instant())
                        && session.getClientKind().isEditorHost())
                .map(session -> {
                    var kind = session.getClientKind();
                    var scopes = kind.scopes().stream()
                            .filter(grant -> claimed.contains(grant.value()))
                            .toList();
                    return new Verified(sessionId, accountId, kind, scopes);
                });
    }
}
