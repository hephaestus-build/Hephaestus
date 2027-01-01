package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

/** What the browser holds for a passkey sign-in: the binding of its challenges, then the new session. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PasskeySignInCookies {
    private final AuthProperties properties;
    private final AuthSessionService sessions;
    private final CsrfTokenRepository csrf;

    /** A value that this server never sets counts as no binding. */
    Optional<UUID> binding(HttpServletRequest request) {
        Cookie cookie = WebUtils.getCookie(request, name());
        if (cookie == null) return Optional.empty();
        try {
            return Optional.of(UUID.fromString(cookie.getValue()));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /** Tabs share the binding. Completing one challenge must leave the others usable. */
    void bind(HttpServletResponse response, UUID browser) {
        var cookie = new Cookie(name(), browser.toString());
        cookie.setMaxAge(Math.toIntExact(PasskeyChallengeStore.LIFETIME.toSeconds()));
        cookie.setHttpOnly(true);
        cookie.setSecure(properties.cookieSecure());
        cookie.setPath("/");
        cookie.setAttribute("SameSite", "Strict");
        response.addCookie(cookie);
    }

    /** Hands over the new session and ends the CSRF token from before it. */
    void startSession(HttpServletRequest request, HttpServletResponse response, HephaestusJwtIssuer.Token token) {
        sessions.setCookie(response, token);
        csrf.saveToken(null, request, response);
    }

    private String name() {
        return properties.cookieSecure() ? "__Host-PASSKEY_SIGN_IN" : "PASSKEY_SIGN_IN";
    }
}
