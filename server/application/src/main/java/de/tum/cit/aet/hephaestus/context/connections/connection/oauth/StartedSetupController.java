package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionNextActionDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/** The connections that an admin started at a provider and nobody finished. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/setups")
@RequireAtLeastWorkspaceAdmin
@Tag(name = "Connections", description = "Workspace integration connection management")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
class StartedSetupController {
    private final StartedSetups setups;
    private final OAuthBrowserBinding browserBinding;

    StartedSetupController(StartedSetups setups, OAuthBrowserBinding browserBinding) {
        this.setups = setups;
        this.browserBinding = browserBinding;
    }

    @GetMapping
    @Operation(
            operationId = "listStartedSetups",
            summary = "List the connections that an admin started and nobody finished",
            description = "Has at most one entry for each integration, the newest.")
    @ApiResponse(responseCode = "200", description = "The started setups")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<StartedSetupDTO> list(WorkspaceContext workspace) {
        return setups.open(workspace.id(), CurrentAccount.requireId());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/{setupId}/continue")
    @Operation(
            operationId = "continueStartedSetup",
            summary = "Continue a started setup",
            description =
                    "Answers with a new page of the provider. Every admin of the workspace can continue the setup. The page that"
                            + " the provider showed before no longer connects anything.")
    @ApiResponse(responseCode = "200", description = "The answer has `nextAction`")
    @ApiResponse(
            responseCode = "404",
            description = "The setup was finished, continued or discarded, or it expired",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The integration is turned off on this instance",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "starts an attempt that changes nothing; its completion is recorded with the connection")
    public ResponseEntity<CreateConnectionResultDTO> continueSetup(
            WorkspaceContext workspace, @PathVariable String setupId, HttpServletResponse response) {
        var redirect = setups.restart(workspace.id(), setupId, CurrentAccount.requireId());
        browserBinding.bind(response, redirect.state());
        return ResponseEntity.ok(new CreateConnectionResultDTO(null, ConnectionNextActionDTO.redirect(redirect)));
    }

    @DeleteMapping("/{setupId}")
    @Operation(operationId = "discardStartedSetup", summary = "Discard a started setup")
    @ApiResponse(responseCode = "204", description = "The setup is gone, and its page at the provider connects nothing")
    @ApiResponse(
            responseCode = "404",
            description = "The setup was finished, continued or discarded, or it expired",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "removes an attempt that connected nothing")
    @RecentSignInExempt(reason = "removes an attempt that connected nothing; an admin can start it again")
    public ResponseEntity<Void> discard(WorkspaceContext workspace, @PathVariable String setupId) {
        setups.discard(workspace.id(), setupId, CurrentAccount.requireId());
        return ResponseEntity.noContent().build();
    }
}
