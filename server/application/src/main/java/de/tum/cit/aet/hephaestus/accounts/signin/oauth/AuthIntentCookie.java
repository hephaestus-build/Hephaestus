package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Auth intent and {@link CookieOAuth2AuthorizationRequestRepository} use separate cookies and encryption AADs. */
public class AuthIntentCookie {

    public static final String COOKIE_NAME = "__Host-AUTH_INTENT";
    private static final String CONFIRMATION = "__Secure-LINK_CONFIRMATION";
    private static final String CONFIRMATION_PATH = ApiPath.of("/user/identities");
    private static final int CONFIRMATION_SECONDS = 300;
    private static final String AAD = "auth-intent";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int MAX_COOKIE_AGE_SECONDS = 600;
    private static final Logger log = LoggerFactory.getLogger(AuthIntentCookie.class);
    private static final SecureRandom RNG = new SecureRandom();
    private static final JsonMapper MAPPER = new JsonMapper();

    private final SecretKeySpec key;
    private final Clock clock;

    public AuthIntentCookie(byte[] aesKeyBytes) {
        this(aesKeyBytes, Clock.systemUTC());
    }

    /** Test seam: inject a fixed clock to assert the server-side age check. */
    AuthIntentCookie(byte[] aesKeyBytes, Clock clock) {
        if (aesKeyBytes.length != 32) {
            throw new IllegalArgumentException("AES-GCM intent key must be 32 bytes, got " + aesKeyBytes.length);
        }
        this.key = new SecretKeySpec(aesKeyBytes, "AES");
        this.clock = clock;
    }

    /**
     * The pre-OAuth intent — populated from /auth/login query params, consumed in the success
     * handler.
     *
     * <p>{@code issuedAt} (epoch millis) is stamped at write time and lives inside the sealed,
     * AES-GCM-authenticated plaintext, so it cannot be forged or replayed past the TTL. The cookie
     * {@code Max-Age} is client-controlled and therefore only a hint; this field is the
     * authoritative freshness check (see {@link AuthIntentCookie#read}). An old cookie minted
     * before this field existed fails to deserialize and is rejected.
     */
    public record Intent(
            @Nullable String workspaceSlug,
            @Nullable String returnTo,
            Mode mode,
            @Nullable Long linkingAccountId,
            long issuedAt,
            @Nullable ClientRequest clientRequest) {
        public enum Mode {
            /** Fresh login — JIT-create Account on first IdP subject we've never seen. */
            LOGIN,
            LINK,
            /**
             * Fresh login for an installed client: ends in a PKCE-bound handoff, never in a cookie.
             */
            CLIENT,
        }

        /**
         * What an installed-client sign-in brings with it: the registered client and callback it
         * returns to, the S256 challenge the handoff code will be bound to, and the client's own
         * {@code state}. Sealed here, the pair is still re-checked against the registry before
         * anything is sent to it.
         */
        public record ClientRequest(String clientId, String redirectUri, String codeChallenge, String state) {}

        public static Intent login(@Nullable String workspaceSlug, @Nullable String returnTo) {
            return new Intent(workspaceSlug, returnTo, Mode.LOGIN, null, System.currentTimeMillis(), null);
        }

        public static Intent link(@Nullable Long currentAccountId, @Nullable String returnTo) {
            return new Intent(null, returnTo, Mode.LINK, currentAccountId, System.currentTimeMillis(), null);
        }

        public static Intent client(ClientRequest clientRequest) {
            return new Intent(null, null, Mode.CLIENT, null, System.currentTimeMillis(), clientRequest);
        }

        /** The installed-client request, only when this intent is one. */
        public @Nullable ClientRequest clientRequestOrNull() {
            return mode == Mode.CLIENT ? clientRequest : null;
        }
    }

    public record Confirmation(long accountId, long identityId, String handle, long expiresAt) {
        public @Nullable String forIdentity(long id) {
            return identityId == id ? handle : null;
        }

        @Override
        public String toString() {
            return "Link confirmation";
        }
    }

    public void writeConfirmation(HttpServletResponse response, long accountId, long identityId, String handle) {
        var message = new Confirmation(
                accountId,
                identityId,
                handle,
                clock.instant().plusSeconds(CONFIRMATION_SECONDS).toEpochMilli());
        response.addCookie(cookie(CONFIRMATION, seal(message, CONFIRMATION), CONFIRMATION_PATH, CONFIRMATION_SECONDS));
    }

    public @Nullable Confirmation takeConfirmation(
            HttpServletRequest request, HttpServletResponse response, long accountId) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (!CONFIRMATION.equals(cookie.getName())) continue;
            response.addCookie(cookie(CONFIRMATION, "", CONFIRMATION_PATH, 0));
            try {
                byte[] plain = decrypt(Base64.getUrlDecoder().decode(cookie.getValue()), CONFIRMATION);
                var message = MAPPER.readValue(plain, Confirmation.class);
                return message.accountId() == accountId && clock.millis() < message.expiresAt() ? message : null;
            } catch (RuntimeException invalid) {
                // A missing or unreadable display hint has no effect on the link.
                return null;
            }
        }
        return null;
    }

    public void write(HttpServletResponse response, Intent intent) {
        response.addCookie(cookie(COOKIE_NAME, seal(intent, AAD), "/", MAX_COOKIE_AGE_SECONDS));
    }

    private String seal(Object message, String aad) {
        byte[] sealed = encrypt(MAPPER.writeValueAsBytes(message), aad);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
    }

    @Nullable
    public Intent read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE_NAME.equals(c.getName())) {
                try {
                    byte[] decoded = Base64.getUrlDecoder().decode(c.getValue());
                    byte[] plain = decrypt(decoded, AAD);
                    Intent intent = MAPPER.readValue(plain, Intent.class);
                    Instant issuedAt = Instant.ofEpochMilli(intent.issuedAt());
                    Instant now = clock.instant();
                    if (issuedAt.isAfter(now) || issuedAt.isBefore(now.minusSeconds(MAX_COOKIE_AGE_SECONDS))) {
                        log.warn("auth.oauth: rejecting stale/future auth-intent cookie");
                        return null;
                    }
                    return intent;
                } catch (RuntimeException ex) {
                    log.warn(
                            "auth.oauth: rejecting tampered, expired or unreadable auth-intent cookie: errorType={}",
                            ex.getClass().getName());
                    return null;
                }
            }
        }
        return null;
    }

    public void clear(HttpServletResponse response) {
        response.addCookie(cookie(COOKIE_NAME, "", "/", 0));
    }

    private static Cookie cookie(String name, String value, String path, int age) {
        Cookie cookie = new Cookie(name, value);
        cookie.setHttpOnly(true);
        cookie.setSecure(true);
        cookie.setPath(path);
        cookie.setMaxAge(age);
        cookie.setAttribute("SameSite", "Lax");
        return cookie;
    }

    static byte[] binding(String purpose) {
        String owner = OrganizationContext.current()
                .map(scope -> scope.id() + ":" + scope.host())
                .orElse("");
        return (purpose + ":" + owner).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] encrypt(byte[] plain, String aad) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RNG.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(binding(aad));
            byte[] ct = cipher.doFinal(plain);
            byte[] out = new byte[nonce.length + ct.length];
            System.arraycopy(nonce, 0, out, 0, nonce.length);
            System.arraycopy(ct, 0, out, nonce.length, ct.length);
            return out;
        } catch (Exception ex) {
            throw new IllegalStateException("auth-intent encrypt failed", ex);
        }
    }

    private byte[] decrypt(byte[] sealed, String aad) {
        if (sealed.length < NONCE_BYTES + (TAG_BITS / 8)) {
            throw new IllegalStateException("auth-intent cookie too short");
        }
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            byte[] ct = new byte[sealed.length - NONCE_BYTES];
            System.arraycopy(sealed, 0, nonce, 0, NONCE_BYTES);
            System.arraycopy(sealed, NONCE_BYTES, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(binding(aad));
            return cipher.doFinal(ct);
        } catch (Exception ex) {
            throw new IllegalStateException("auth-intent decrypt failed", ex);
        }
    }
}
