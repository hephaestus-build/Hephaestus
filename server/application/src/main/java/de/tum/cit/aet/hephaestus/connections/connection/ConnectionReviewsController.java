package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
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
    @Operation(summary = "Check whether Hephaestus may comment on this connection")
    public ConnectionReviewsDTO getConnectionReviews(WorkspaceContext workspace, @PathVariable long id) {
        return new ConnectionReviewsDTO(reviews.enabled(workspace.id(), id));
    }

    @PutMapping
    @Operation(summary = "Turn on Reviews and choose whether Hephaestus may comment on this connection")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @RequiresRecentSignIn(refusal = "WORKSPACE_REVIEW_PERMISSION")
    public ConnectionReviewsDTO setConnectionReviews(
            WorkspaceContext workspace, @PathVariable long id, @Valid @RequestBody ConnectionReviewsDTO choice) {
        reviews.choose(workspace.id(), id, CurrentAccount.requireId(), choice.enabled());
        return choice;
    }
}
