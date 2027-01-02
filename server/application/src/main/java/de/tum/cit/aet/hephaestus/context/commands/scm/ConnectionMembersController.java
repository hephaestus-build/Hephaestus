package de.tum.cit.aet.hephaestus.context.commands.scm;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UpdateConnectionMembersRequestDTO;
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
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/members")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections", description = "Workspace integration connection management")
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no such connection to a code host",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
class ConnectionMembersController {
    private final ConnectionMembers members;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping
    @Operation(
            summary = "Read whether people from a connection can join, and how many would",
            operationId = "getConnectionMembers")
    @ApiResponse(responseCode = "200", description = "The choice and its effect now")
    ConnectionMembersDTO read(WorkspaceContext workspace, @PathVariable long connectionId) {
        return members.read(workspace.id(), connectionId);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PatchMapping
    @Operation(
            summary = "Choose whether people from a connection can join",
            operationId = "updateConnectionMembers",
            description =
                    "Turning it on starts a sync, which lets the people join. Turning it off ends the memberships that only this connection gives.")
    @ApiResponse(responseCode = "200", description = "The stored choice and its effect")
    @ApiResponse(
            responseCode = "400",
            description = "The body has no choice",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The connection is not active, or another request changes one of the members. Nothing changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MEMBER_CONNECTION")
    ConnectionMembersDTO update(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody UpdateConnectionMembersRequestDTO request) {
        return members.change(
                workspace.id(), connectionId, request.enabled(), Objects.requireNonNull(CurrentAccount.idOrNull()));
    }
}
