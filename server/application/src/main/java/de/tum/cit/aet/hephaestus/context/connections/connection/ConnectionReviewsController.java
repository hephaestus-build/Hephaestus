package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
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
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{id}/reviews")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace or needs a recent sign-in to change the choice",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The connection does not exist, or the account cannot open the workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionReviewsController {
    private final ConnectionReviews reviews;

    public record ConnectionReviewsDTO(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description =
                            "Allow Hephaestus to comment, reply, react, edit its comments, and resolve or reopen its own threads where supported.")
            @NotNull
            Boolean enabled) {}

    @GetMapping
    @ApiResponse(responseCode = "200", description = "Whether Hephaestus may comment", useReturnTypeSchema = true)
    @Operation(summary = "Check whether Hephaestus may comment on this connection")
    public ConnectionReviewsDTO getConnectionReviews(WorkspaceContext workspace, @PathVariable long id) {
        return new ConnectionReviewsDTO(reviews.enabled(workspace.id(), id));
    }

    @PutMapping
    @ApiResponse(responseCode = "200", description = "The stored choice", useReturnTypeSchema = true)
    @Operation(summary = "Turn on Reviews and choose whether Hephaestus may comment on this connection")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @RequiresRecentSignIn(refusal = "WORKSPACE_REVIEW_PERMISSION")
    public ConnectionReviewsDTO setConnectionReviews(
            WorkspaceContext workspace, @PathVariable long id, @Valid @RequestBody ConnectionReviewsDTO choice) {
        reviews.choose(workspace.id(), id, CurrentAccount.requireId(), choice.enabled());
        return choice;
    }
}
