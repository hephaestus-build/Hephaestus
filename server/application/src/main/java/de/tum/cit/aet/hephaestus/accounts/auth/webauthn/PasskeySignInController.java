package de.tum.cit.aet.hephaestus.accounts.auth.webauthn;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.auth.PasskeySignInPaths;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.ReturnToValidator;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

@RestController
@ConditionalOnServerRole
@PreAuthorize("permitAll()")
@Tag(name = "Passkeys")
@RequiredArgsConstructor
public class PasskeySignInController {
    private final PasskeyService passkeys;
    private final PasskeyChallengeStore challenges;
    private final AuthProperties properties;
    private final AuthSessionService sessions;
    private final CsrfTokenRepository csrf;
    private final AuthEventLogger audit;

    @AuditExempt(reason = "A challenge starts no session and identifies no account")
    @RateLimited(RateLimit.PASSKEY_SIGN_IN)
    @PostMapping(PasskeySignInPaths.OPTIONS)
    @Operation(operationId = "getPasskeySignInOptions", summary = "Start sign-in with a passkey")
    public PasskeyService.PasskeyOptionsDTO options(HttpServletRequest request, HttpServletResponse response) {
        Cookie cookie = WebUtils.getCookie(request, cookieName());
        UUID browser = cookie == null ? UUID.randomUUID() : UUID.fromString(cookie.getValue());
        var options = passkeys.signInOptions(browser);
        response.addCookie(binding(browser.toString()));
        return options;
    }

    public record PasskeySignInDTO(@NonNull String returnTo) {}

    @AuditExempt(reason = "Sign-in records LOGIN or LOGIN_FAILED in the authentication log")
    @RateLimited(RateLimit.PASSKEY_SIGN_IN)
    @PostMapping(PasskeySignInPaths.SIGN_IN)
    @Operation(operationId = "signInWithPasskey", summary = "Sign in with a passkey")
    public PasskeySignInDTO signIn(
            @Valid @RequestBody PasskeyController.VerifyPasskeyRequestDTO body,
            @RequestParam(required = false) @Nullable String returnTo,
            HttpServletRequest request,
            HttpServletResponse response) {
        Cookie cookie = WebUtils.getCookie(request, cookieName());
        if (cookie == null) throw new PasskeyRequiredException();
        String options = challenges.consume(body.challengeId(), null, UUID.fromString(cookie.getValue()), "SIGN_IN");
        var signedIn = passkeys.signIn(options, body.credentialJson(), request);
        sessions.setCookie(response, signedIn.token());
        csrf.saveToken(null, request, response);
        audit.event(AuthEvent.EventType.LOGIN, AuthEvent.Result.SUCCESS)
                .account(signedIn.accountId())
                .details("{\"method\":\"passkey\"}")
                .record();
        return new PasskeySignInDTO(ReturnToValidator.safeOrFallback(returnTo));
    }

    private String cookieName() {
        return properties.cookieSecure() ? "__Host-PASSKEY_SIGN_IN" : "PASSKEY_SIGN_IN";
    }

    private Cookie binding(String value) {
        var cookie = new Cookie(cookieName(), value);
        // Tabs share the binding. Completing one challenge must leave the others usable.
        cookie.setMaxAge(Math.toIntExact(PasskeyService.CHALLENGE_LIFETIME.toSeconds()));
        cookie.setHttpOnly(true);
        cookie.setSecure(properties.cookieSecure());
        cookie.setPath("/");
        cookie.setAttribute("SameSite", "Strict");
        return cookie;
    }
}
