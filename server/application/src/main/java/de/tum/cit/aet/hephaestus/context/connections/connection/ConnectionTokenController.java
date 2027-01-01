package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** The stored token of one connection: its state at the provider, and a new token in its place. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections", description = "Workspace integration connection management")
public class ConnectionTokenController {

    private final ConnectionTokenReplacement tokens;
    private final StoredTokens stored;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{connectionId}/token")
    @Operation(
            operationId = "getConnectionTokenState",
            summary = "Read the live state of the token of a connection",
            description =
                    "Hephaestus asks the provider now. The answer says whether the provider still accepts the "
                            + "stored token and which requested permissions it lacks, if the provider names them. If the token can read its own description, the answer also has its name, expiry and last use.")
    @ApiResponse(responseCode = "200", description = "The state of the stored token")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no active connection with this ID, or the connection has no token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus cannot read the state of a token of this integration",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer about the token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider limits requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ConnectionTokenStateDTO getConnectionTokenState(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return stored.state(workspace.id(), connectionId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PutMapping("/{connectionId}/token")
    @RequiresRecentSignIn(refusal = "WORKSPACE_TOKEN_REPLACEMENT")
    @Operation(
            operationId = "replaceConnectionToken",
            summary = "Replace the token of a connection",
            description =
                    "Hephaestus asks the provider about the new token first. If the provider does not confirm it, "
                            + "the stored token stays. The connection and the work that Hephaestus copied stay in each case.")
    @ApiResponse(responseCode = "204", description = "The new token is stored")
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an admin of this workspace or needs a recent sign-in",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The token is missing or too long",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The connection takes no token or is not active, the integration is off on this server, or the workspace, "
                            + "the connection or its token changed during the request",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The provider refused the token, or the token does not reach the work of this connection",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "502",
            description = "The provider gave no answer that confirms or refuses the token",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider limits requests; Retry-After says when to try again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_TOKEN")
    public ResponseEntity<Void> replaceConnectionToken(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody ReplaceConnectionTokenRequestDTO request) {
        tokens.replace(workspace.id(), connectionId, request.token(), CurrentAccount.requireId());
        return ResponseEntity.noContent().build();
    }
}
