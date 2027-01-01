package de.tum.cit.aet.hephaestus.accounts.signin.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnServerRole
@RestController
@RequestMapping("/auth")
@Tag(name = "Auth", description = "Session lifecycle")
public class AuthLifecycleController {

    private final AuthSessionService sessionService;
    private final CsrfLogoutHandler csrfLogout;

    public AuthLifecycleController(AuthSessionService sessionService, CsrfTokenRepository csrfTokens) {
        this.sessionService = sessionService;
        this.csrfLogout = new CsrfLogoutHandler(csrfTokens);
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    @Operation(
            summary = "Log out — revoke the current token + clear the cookie",
            description = "An installed-client access token ends its whole session.",
            operationId = "logout")
    @ApiResponse(responseCode = "204", description = "Session ended")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        sessionService.logout(
                CurrentAccount.requireId(), CurrentAccount.requireJti(), CurrentAccount.sessionIdOrNull(), response);
        if (CurrentAccount.sessionIdOrNull() == null) {
            csrfLogout.logout(request, response, null);
        }
        return ResponseEntity.noContent().build();
    }

    @RateLimited(RateLimit.REFRESH)
    @PostMapping("/refresh")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Renew the browser session", operationId = "refresh")
    @ApiResponse(responseCode = "204", description = "Session renewal completed")
    @ApiResponse(responseCode = "400", description = "The token belongs to an installed-client session")
    @ApiResponse(responseCode = "401", description = "Session has ended")
    public ResponseEntity<Void> refresh(HttpServletRequest request, HttpServletResponse response) {
        if (CurrentAccount.sessionIdOrNull() != null) {
            // An installed-client session rotates through its refresh secret, which keeps its family and
            // deadline in step; a cookie rotation here would mint a token outside that family.
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Refresh installed-client sessions at /auth/client/refresh.");
        }
        boolean sessionContinues = sessionService.refresh(
                CurrentAccount.requireId(),
                CurrentAccount.requireJti(),
                TokenConstraints.browserSession(
                        CurrentAccount.sessionExpiresAt(),
                        CurrentAccount.authTime(),
                        CurrentAccount.passkeyTime(),
                        CurrentAccount.passkeyCredential()),
                request,
                response);
        if (!sessionContinues) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Your session has ended. Sign in again.");
        }
        return ResponseEntity.noContent().build();
    }
}
