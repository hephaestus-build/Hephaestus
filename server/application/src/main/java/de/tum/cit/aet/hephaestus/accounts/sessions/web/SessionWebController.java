package de.tum.cit.aet.hephaestus.accounts.sessions.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.principal.HostScope;
import de.tum.cit.aet.hephaestus.accounts.account.principal.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Active-session inventory + revocation. Each non-revoked, non-expired browser token and each live
 * installed-client session of the current account is a "session". Thin adapter over
 * {@link AuthSessionService}.
 */
@ConditionalOnServerRole
@RestController
@RequestMapping("/user/sessions")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
public class SessionWebController {

    private final AuthSessionService sessionService;

    public SessionWebController(AuthSessionService sessionService) {
        this.sessionService = sessionService;
    }

    /** What signed in: the web app, or an installed client. */
    @Schema(name = "SessionClient")
    public enum SessionClient {
        WEB,
        BROWSER_EXTENSION,
        MCP_CLIENT,
        FIGMA_PLUGIN,
    }

    /**
     * @param sessionId the session, unchanged while its tokens rotate; signing out takes it
     * @param expiresAt when the token expires; for an installed client, the session's own deadline
     * @param client    what signed in
     * @param deviceLabel what the person calls an editor-host install; absent for the other clients
     * @param scopes    what an editor-host session may do, fixed by its kind; empty for the other clients
     */
    public record SessionViewDTO(
            @NonNull UUID sessionId,
            @Nullable Instant issuedAt,
            @NonNull Instant expiresAt,
            @Nullable String userAgent,
            @Nullable String ip,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean current,
            @NonNull SessionClient client,
            @Nullable String deviceLabel,
            @NonNull List<String> scopes) {}

    @GetMapping
    @Operation(summary = "List active sessions for the current user", operationId = "listSessions")
    public ResponseEntity<List<SessionViewDTO>> list() {
        UUID currentJti = CurrentAccount.requireJti();
        UUID currentSessionId = CurrentAccount.sessionIdOrNull();
        List<SessionViewDTO> views = sessionService.activeSessions(CurrentAccount.requireId()).stream()
                .map(entry -> new SessionViewDTO(
                        entry.sessionId(),
                        entry.issuedAt(),
                        entry.expiresAt(),
                        entry.userAgent(),
                        entry.ip(),
                        entry.jti().equals(currentJti)
                                || (currentSessionId != null && currentSessionId.equals(entry.sessionId())),
                        client(entry.clientKind()),
                        entry.deviceLabel(),
                        entry.clientKind() == null
                                ? List.of()
                                : entry.clientKind().scopes().stream()
                                        .map(HostScope::value)
                                        .toList()))
                .toList();
        return ResponseEntity.ok(views);
    }

    private static SessionClient client(@Nullable InstalledClientKind kind) {
        if (kind == null) {
            return SessionClient.WEB;
        }
        return switch (kind) {
            case BROWSER_EXTENSION -> SessionClient.BROWSER_EXTENSION;
            case MCP_CLIENT -> SessionClient.MCP_CLIENT;
            case FIGMA_PLUGIN -> SessionClient.FIGMA_PLUGIN;
        };
    }

    @DeleteMapping("/{sessionId}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "JWT_REVOKED")
    @Operation(
            summary = "Revoke a single session",
            description =
                    "Requires a recent sign-in. Ends the session with every token it rotated through. An id that is not one of your sessions is not found.",
            operationId = "revokeSession")
    @ApiResponse(responseCode = "204", description = "Session revoked")
    @ApiResponse(responseCode = "404", description = "Not one of your sessions")
    public ResponseEntity<Void> revoke(@PathVariable UUID sessionId) {
        sessionService.revokeSession(CurrentAccount.requireId(), sessionId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Ending other sessions, individually or together, needs a recent sign-in (ASVS 5.0 V7.5.2).
     * The account menu's sign-out remains available without a recent sign-in.
     */
    @DeleteMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "JWT_REVOKED")
    @Operation(summary = "Revoke all sessions except the current one", operationId = "revokeOtherSessions")
    @ApiResponse(responseCode = "204", description = "Other sessions revoked")
    public ResponseEntity<Void> revokeAllOthers() {
        sessionService.revokeAllExcept(
                CurrentAccount.requireId(), CurrentAccount.requireJti(), CurrentAccount.sessionIdOrNull());
        return ResponseEntity.noContent().build();
    }
}
