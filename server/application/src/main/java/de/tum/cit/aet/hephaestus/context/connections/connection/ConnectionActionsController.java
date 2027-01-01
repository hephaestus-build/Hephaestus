package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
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
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** What Hephaestus may do in the tool of one connection. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/actions")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Connections")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace, or the change needs a recent sign-in",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace has no connection with this ID, or it is not active and cannot change",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class ConnectionActionsController {
    private final ConnectionPermissions permissions;

    public record ConnectionActionDTO(
            Integration.@NonNull Operation action,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether Hephaestus may take this action. Each new connection starts with none.")
            boolean allowed) {}

    public record ChooseConnectionActionsDTO(
            @Schema(
                    description =
                            "Every action that Hephaestus may take. An empty list makes the connection read-only.")
            @NotNull
            Set<Integration.@NotNull Operation> allowed) {}

    @GetMapping
    @Operation(operationId = "listConnectionActions", summary = "List what Hephaestus can do through a connection")
    @ApiResponse(responseCode = "200", description = "Each action that the tool of this connection supports")
    public List<ConnectionActionDTO> listConnectionActions(
            WorkspaceContext workspace, @PathVariable long connectionId) {
        return permissions.list(workspace.id(), connectionId).entrySet().stream()
                .map(action -> new ConnectionActionDTO(action.getKey(), action.getValue()))
                .toList();
    }

    @PutMapping
    @Operation(
            operationId = "chooseConnectionActions",
            summary = "Choose what Hephaestus may do through a connection",
            description =
                    "Messages that wait are checked again before they are sent. Hephaestus may still take back its own "
                            + "reactions and comments after the action is no longer allowed.")
    @ApiResponse(responseCode = "200", description = "Each action after the change")
    @ApiResponse(
            responseCode = "400",
            description = "The tool of this connection does not support one of the actions",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @RequiresRecentSignIn(refusal = "WORKSPACE_REVIEW_PERMISSION")
    public List<ConnectionActionDTO> chooseConnectionActions(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @Valid @RequestBody ChooseConnectionActionsDTO request) {
        permissions.choose(workspace.id(), connectionId, CurrentAccount.requireId(), request.allowed());
        return listConnectionActions(workspace, connectionId);
    }
}
