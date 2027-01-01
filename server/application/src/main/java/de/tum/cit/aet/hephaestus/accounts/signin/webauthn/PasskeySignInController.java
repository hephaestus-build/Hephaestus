package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.PasskeySignInPaths;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.ReturnToValidator;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@PreAuthorize("permitAll()")
@Tag(name = "Passkeys")
@RequiredArgsConstructor
public class PasskeySignInController {
    private final PasskeySignInService passkeys;
    private final PasskeyChallengeStore challenges;
    private final PasskeySignInCookies cookies;
    private final AuthEventLogger audit;

    @AuditExempt(reason = "A challenge starts no session and identifies no account")
    @RateLimited(RateLimit.PASSKEY_SIGN_IN)
    @PostMapping(PasskeySignInPaths.OPTIONS)
    @Operation(operationId = "getPasskeySignInOptions", summary = "Start sign-in with a passkey")
    public PasskeyService.PasskeyOptionsDTO options(HttpServletRequest request, HttpServletResponse response) {
        UUID browser = cookies.binding(request).orElseGet(UUID::randomUUID);
        var options = passkeys.options(browser);
        cookies.bind(response, browser);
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
        UUID browser = cookies.binding(request).orElseThrow(PasskeyRequiredException::new);
        // The challenge is spent in its own transaction, so a refused proof cannot use it again.
        String options = challenges.consume(body.challengeId(), null, browser, PasskeySignInService.PURPOSE);
        var signedIn = passkeys.signIn(options, body.credentialJson(), request);
        cookies.startSession(request, response, signedIn.token());
        audit.event(AuthEvent.EventType.LOGIN, AuthEvent.Result.SUCCESS)
                .account(signedIn.accountId())
                .details("{\"method\":\"passkey\"}")
                .record();
        return new PasskeySignInDTO(ReturnToValidator.safeOrFallback(returnTo));
    }
}
