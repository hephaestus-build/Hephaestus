package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.security.HostAddresses;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Mints Hephaestus's cookie-bound access JWTs.
 *
 * <h2>Claim shape</h2>
 * The cookie carries no personal data: the web app reads names from the API (NIST SP 800-63B-4 § 5.1.1).
 * <pre>
 * iss                — {@link AuthProperties#issuer}
 * sub                — {@code Account.id} as a decimal string
 * aud                — default {@link AuthProperties#audience} (caller can override per-issue)
 * jti                — fresh UUID; also INSERTed into {@code issued_jwt} so revocation can short-circuit
 * iat                — {@link Clock#instant()} of the issuing pod
 * exp                — {@code iat + accessTtl}
 * roles              — flat string array of granted roles (Hephaestus-specific; the authority converter reads it)
 * session_exp        — absolute session ceiling (epoch seconds); see {@link TokenConstraints}
 * auth_time          — last interactive sign-in (epoch seconds, standard OIDC claim); see {@link TokenConstraints}
 * sid                — installed-client session id (standard OIDC claim); only on tokens a client session holds
 * </pre>
 *
 * <h2>Issuance contract</h2>
 * Every successful {@link #issue} call is paired with an {@code issued_jwt} INSERT in the
 * same transaction. The {@code jti} is committed before the cookie is set on the response —
 * if the DB write fails, no JWT escapes.
 *
 * <p>Every issuance first share-locks the account row and re-checks that the account is ACTIVE.
 * Account-wide revocation write-locks the same row before it revokes, so the two serialize: either the
 * revocation sees the new row and revokes it, or the issuance sees the revocation's outcome.
 */
@ConditionalOnServerRole
@Service
public class HephaestusJwtIssuer {

    private final JwtEncoder encoder;
    private final JwtSigningKeyService keyService;
    private final IssuedJwtRepository issuedJwtRepository;
    private final AccountRepository accountRepository;
    private final JwtPrincipalFactory principalFactory;
    private final AuthProperties properties;
    private final Clock clock;

    public HephaestusJwtIssuer(
            JwtSigningKeyService keyService,
            IssuedJwtRepository issuedJwtRepository,
            AccountRepository accountRepository,
            JwtPrincipalFactory principalFactory,
            AuthProperties properties,
            Clock clock) {
        this.keyService = keyService;
        this.issuedJwtRepository = issuedJwtRepository;
        this.accountRepository = accountRepository;
        this.principalFactory = principalFactory;
        this.properties = properties;
        this.clock = ControlledClock.operationalClock(clock);
        this.encoder = buildEncoder(keyService);
    }

    private static JwtEncoder buildEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    /**
     * Mint a new access JWT for {@code accountId}, recording the {@code jti} in {@code issued_jwt} in the
     * same transaction. Claim shape: see the class Javadoc.
     *
     * <p>The token's {@code exp} is capped at the earliest of {@code now + accessTtl} and the ceilings in
     * {@code constraints}, and those ceilings are also carried as claims, so {@code AuthSessionService
     * .refresh} re-caps the rotated token at the same instants — a rolling silent refresh cannot
     * extend a session (OWASP absolute timeout).
     *
     * <p>The roles and status baked in are read after the account row is share-locked, never
     * from a principal a caller assembled earlier: a demotion or suspension that commits while this
     * issuance waits for the lock is what the token carries.
     *
     * @param accountId   the account to mint for; must be ACTIVE, otherwise 403.
     * @param constraints the authority and deadlines carried across rotations.
     * @param request     used to capture {@code user_agent} + remote IP into the revocation row.
     */
    @Transactional
    public Token issue(Long accountId, TokenConstraints constraints, @Nullable HttpServletRequest request) {
        if (constraints.sessionId() != null) {
            throw new IllegalArgumentException("installed-client tokens are issued with their refresh secret");
        }
        return mint(accountId, constraints, null, null, request);
    }

    /**
     * Mint the successor of the browser token {@code predecessorJti}. The predecessor stays valid until
     * the successor's first use, so the browser keeps a working token if the response is lost.
     */
    @Transactional
    public Token issueSuccessor(
            Long accountId, TokenConstraints constraints, UUID predecessorJti, @Nullable HttpServletRequest request) {
        if (constraints.sessionId() != null) {
            throw new IllegalArgumentException("installed-client tokens rotate through their refresh secret");
        }
        return mint(accountId, constraints, null, predecessorJti, request);
    }

    /**
     * Mint an installed-client session's access token, recording its {@code sid} and the hash of the
     * refresh secret issued with it on the same {@code issued_jwt} row. A token that is issued without a
     * secret (the rotation grace of ADR 0175) records no hash.
     */
    @Transactional
    public Token issueForClientSession(
            Long accountId,
            TokenConstraints constraints,
            @Nullable String refreshTokenHash,
            @Nullable HttpServletRequest request) {
        Objects.requireNonNull(constraints.sessionId(), "a client-session token carries its sid");
        return mint(accountId, constraints, refreshTokenHash, null, request);
    }

    /** Re-signs an already recorded unused browser successor without extending its lifetime or changing its row. */
    @Transactional
    public Token resignSuccessor(Long accountId, IssuedJwt successor, TokenConstraints constraints) {
        if (!accountId.equals(successor.getAccountId())
                || successor.getUsedAt() != null
                || successor.getPredecessorJti() == null
                || successor.getSessionId() != null
                || constraints.sessionId() != null) {
            throw new IllegalArgumentException("an unused browser successor is required");
        }
        return sign(
                principal(accountId),
                constraints,
                successor.getJti(),
                successor.getIssuedAt(),
                successor.getExpiresAt());
    }

    private JwtPrincipal principal(Long accountId) {
        return principalFactory.forAuthority(
                accountId,
                accountRepository
                        .lockAuthorityForShare(accountId)
                        .orElseThrow(
                                () -> new ResponseStatusException(HttpStatus.FORBIDDEN, "The account is not active.")));
    }

    private Token sign(JwtPrincipal principal, TokenConstraints constraints, UUID jti, Instant now, Instant expiresAt) {
        Instant sessionExpiresAt = constraints.sessionExpiresAt();
        JWK signingKey = keyService.currentSigningKey();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(OrganizationContext.publicAddress(properties.issuer()).toString())
                .subject(String.valueOf(principal.accountId()))
                .id(jti.toString())
                .issuedAt(now)
                .expiresAt(expiresAt);
        TokenConstraints.ScopedAudience scoped = constraints.scoped();
        if (scoped == null) {
            claims.audience(List.of(properties.audience())).claim("roles", List.copyOf(principal.roles()));
        } else {
            // An MCP or editor-host token reaches one resource and nothing else: a scope claim and no web-app audience,
            // so the REST decoder refuses it, and no roles, so instance-admin elevation cannot happen on its path.
            claims.audience(List.of(scoped.resource())).claim("scope", scoped.scope());
        }
        if (sessionExpiresAt != null) {
            // Absolute session ceiling (epoch seconds), constant across refreshes (OWASP absolute timeout).
            claims.claim("session_exp", sessionExpiresAt.getEpochSecond());
        }
        if (constraints.authTime() != null) {
            // Stamped once by the login that completed the OAuth dance and copied verbatim through every
            // rotation: a silent refresh must not make a session look freshly signed in.
            claims.claim("auth_time", constraints.authTime().getEpochSecond());
        }
        if (constraints.passkeyTime() != null) {
            claims.claim("passkey_time", constraints.passkeyTime().getEpochSecond());
            if (constraints.passkeyCredential() != null) {
                claims.claim("passkey_credential", constraints.passkeyCredential());
            }
        }
        if (constraints.sessionId() != null) {
            claims.claim("sid", constraints.sessionId().toString());
        }
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.ES256)
                .keyId(signingKey.getKeyID())
                .build();
        Jwt jwt = encoder.encode(JwtEncoderParameters.from(header, claims.build()));

        return new Token(jwt.getTokenValue(), jti, expiresAt);
    }

    private Token mint(
            Long accountId,
            TokenConstraints constraints,
            @Nullable String refreshTokenHash,
            @Nullable UUID predecessorJti,
            @Nullable HttpServletRequest request) {
        JwtPrincipal principal = principal(accountId);
        Instant sessionExpiresAt = constraints.sessionExpiresAt();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTtl());
        if (sessionExpiresAt != null && sessionExpiresAt.isBefore(expiresAt)) {
            expiresAt = sessionExpiresAt;
        }
        // JWT deadlines are serialized as whole seconds, so the wire token expires at the truncated
        // instant. issued_jwt keeps the untruncated one, and its active-token check would then answer
        // "still valid" for the fraction of a second the presented token is already expired.
        expiresAt = expiresAt.truncatedTo(ChronoUnit.SECONDS);
        UUID jti = UUID.randomUUID();
        Token token = sign(principal, constraints, jti, now, expiresAt);

        IssuedJwt row = new IssuedJwt(jti, principal.accountId(), now, expiresAt);
        row.setSessionId(constraints.sessionId());
        row.setRefreshTokenHash(refreshTokenHash);
        row.setPredecessorJti(predecessorJti);
        if (request != null) {
            String ua = request.getHeader("User-Agent");
            if (ua != null && ua.length() > 512) {
                ua = ua.substring(0, 512);
            }
            row.setUserAgent(ua);
            // Audit IP is best-effort. The ip_inet column is Postgres `inet`; an unparseable value
            // (proxy rewrite, spoofed harness, IPv6 scope id) would make the issued_jwt INSERT throw
            // and — because issuance is transactional — block login entirely. Drop an invalid address
            // to null so bad audit metadata can never fail token issuance.
            row.setIpInet(sanitizeIp(request.getRemoteAddr()));
        }
        issuedJwtRepository.save(row);

        return token;
    }

    /**
     * Return {@code raw} only if it is an IP literal; otherwise null. It never looks a name up: the peer address can come
     * from a forwarded header, and issuance runs in a transaction. Keeps a malformed audit IP from failing the
     * {@code ip_inet} (Postgres {@code inet}) INSERT and thus blocking issuance.
     */
    @Nullable
    static String sanitizeIp(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        // PostgreSQL's inet type has no zone id.
        return raw.indexOf('%') < 0 && HostAddresses.literal(raw).isPresent() ? raw : null;
    }

    /**
     * The freshly-minted token. {@link #value()} is what goes into the cookie; {@link #jti()}
     * is exposed so callers can correlate audit rows.
     */
    public record Token(String value, UUID jti, Instant expiresAt) {
        @Override
        public String toString() {
            return "Token[value=***, jti=" + jti + ", expiresAt=" + expiresAt + "]";
        }
    }
}
