package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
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
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{id}/pause")
@RequireAtLeastWorkspaceAdmin
@RecentSignInExempt(reason = "The same admin can undo both at once. Neither stores a credential nor gives access.")
@RequiredArgsConstructor
@Tag(name = "Connections")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionPauseController {
    private final ConnectionPauses pauses;

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Pause a connection",
            description =
                    "Hephaestus then reads, reviews and posts nothing new through the connection. It can still take "
                            + "back its own comments and reactions, for example when it erases the data of a person. It "
                            + "keeps the stored data and the events that arrive. A paused connection stays paused with "
                            + "its first date.")
    @ApiResponse(responseCode = "204", description = "The connection is paused")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection ended",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public void pauseConnection(WorkspaceContext workspace, @PathVariable long id) {
        pauses.pause(workspace.id(), id, CurrentAccount.requireId());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "Resume a connection",
            description =
                    "Hephaestus handles the events that waited and syncs what the pause missed. For a connection that "
                            + "is not paused, nothing changes.")
    @ApiResponse(responseCode = "204", description = "The connection is not paused")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no connection with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The connection ended",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONNECTION_AUDIT)
    public void resumeConnection(WorkspaceContext workspace, @PathVariable long id) {
        pauses.resume(workspace.id(), id, CurrentAccount.requireId());
    }
}
