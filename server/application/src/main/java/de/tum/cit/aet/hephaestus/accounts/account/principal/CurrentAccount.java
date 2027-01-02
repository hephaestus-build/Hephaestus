package de.tum.cit.aet.hephaestus.accounts.account.principal;

import de.tum.cit.aet.hephaestus.platform.security.JwtSession;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Resolves the current Hephaestus account from the validated JWT in the security context.
 *
 * <p>Our JWTs carry {@code sub = Account.id} (decimal), {@code jti} (UUID), and optionally
 * session deadlines. JwtSession reads the session identifiers so controllers
 * stay declarative.
 */
@NamedInterface("current-account")
public final class CurrentAccount {

    private CurrentAccount() {}

    /** The authenticated account id ({@code sub}), or throws 401 if absent / unparseable. */
    public static Long requireId() {
        return JwtSession.requireId();
    }

    /** Whether a validated token is present at all — i.e. someone, rather than a background job, is acting. */
    public static boolean isAuthenticated() {
        return JwtSession.jwtOrNull() != null;
    }

    /**
     * The authenticated account id ({@code sub}), or {@code null} when there is no token or its subject
     * is not an account id. Callers that must not fail the request over it use this; controllers want
     * {@link #requireId()}, which 401s instead. Pair it with {@link #isAuthenticated()} when the two
     * null causes ("nobody is signed in" vs "signed in but unresolvable") mean different things.
     */
    @Nullable
    public static Long idOrNull() {
        Jwt jwt = JwtSession.jwtOrNull();
        if (jwt == null) {
            return null;
        }
        try {
            return Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The jti of the current token, for revocation on logout / refresh. */
    public static UUID requireJti() {
        return JwtSession.requireJti();
    }

    /**
     * The installed-client session the current token belongs to ({@code sid}), or null for a browser
     * token. A token with a malformed {@code sid} is refused rather than treated as a browser token.
     */
    @Nullable
    public static UUID sessionIdOrNull() {
        return JwtSession.sessionIdOrNull();
    }

    /** Roles from the JWT's flat {@code roles} claim; empty if absent. */
    public static List<String> roles() {
        Jwt jwt = JwtSession.jwtOrNull();
        if (jwt == null) {
            return List.of();
        }
        if (jwt.getClaims().get("roles") instanceof List<?> roles) {
            return roles.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .toList();
        }
        return List.of();
    }

    /**
     * The current access token's expiry as epoch seconds ({@code exp}), or null if absent. Exposed on
     * {@code /user} so the SPA can schedule a proactive, before-expiry refresh (the BFF pattern) instead
     * of discovering the expiry only when a request 401s.
     */
    @Nullable
    public static Long accessTokenExpiresAt() {
        Jwt jwt = JwtSession.jwtOrNull();
        if (jwt == null || jwt.getExpiresAt() == null) {
            return null;
        }
        return jwt.getExpiresAt().getEpochSecond();
    }

    /**
     * Absolute session ceiling ({@code session_exp} claim, epoch seconds) if present, else null. Set at
     * login and carried unchanged through refreshes so the rolling renewal cannot extend a session past
     * it (OWASP absolute timeout). {@code AuthSessionService.refresh} reads it to re-cap the new token.
     */
    @Nullable
    public static Instant sessionExpiresAt() {
        Jwt jwt = JwtSession.jwtOrNull();
        if (jwt == null) {
            return null;
        }
        Object sessionExp = jwt.getClaim("session_exp");
        if (sessionExp instanceof Number n) {
            return Instant.ofEpochSecond(n.longValue());
        }
        return null;
    }

    /**
     * When the account last completed an interactive sign-in ({@code auth_time}), or {@code null} when
     * the token predates the claim. Absence is not authority: a caller with no {@code auth_time} never
     * satisfies a recent-sign-in requirement.
     */
    @Nullable
    public static Instant authTime() {
        Jwt jwt = JwtSession.jwtOrNull();
        if (jwt == null) {
            return null;
        }
        Object authTime = jwt.getClaim("auth_time");
        return authTime instanceof Number seconds ? Instant.ofEpochSecond(seconds.longValue()) : null;
    }

    @Nullable
    public static Instant passkeyTime() {
        Jwt jwt = JwtSession.jwtOrNull();
        Object time = jwt == null ? null : jwt.getClaim("passkey_time");
        return time instanceof Number seconds ? Instant.ofEpochSecond(seconds.longValue()) : null;
    }

    /** The passkey credential whose assertion set {@link #passkeyTime()}, or {@code null} when the token names none. */
    @Nullable
    public static String passkeyCredential() {
        Jwt jwt = JwtSession.jwtOrNull();
        return jwt == null || passkeyTime() == null ? null : jwt.getClaimAsString("passkey_credential");
    }

    /** The principal that acts for an account without an app token, such as an editor host's session, or null. */
    @Nullable
    public static AccountPrincipal principalOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AccountPrincipal principal ? principal : null;
    }
}
