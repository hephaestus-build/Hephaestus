package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The actions of one connection that may or may not have happened in the tool. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/connections/{connectionId}/unconfirmed-actions")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Validated
@Tag(name = "Connections")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class UnconfirmedActionController {
    private final UnconfirmedActions actions;

    public record UnconfirmedActionDTO(
            @NonNull UUID id,

            @Schema(description = "What Hephaestus tried to do. Absent when this server runs without the tool")
            Integration.@Nullable Operation action,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether Hephaestus tried to take the action back")
            boolean undo,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The work item of the action")
            long itemId,

            @Schema(description = "When Hephaestus stopped looking") @NonNull
            Instant endedAt) {}

    /** What the provider says about the action. */
    public enum UnconfirmedActionResult {
        /** It happened. */
        DONE,
        /** It did not happen, and Hephaestus does not repeat it. */
        NOT_DONE,
        /** The provider did not say. The action stays in the list. */
        UNKNOWN
    }

    public record UnconfirmedActionCheckDTO(@NonNull UnconfirmedActionResult result) {}

    @GetMapping
    @Operation(
            operationId = "listUnconfirmedActions",
            summary = "List the actions of a connection whose outcome is unknown",
            description = "The provider did not answer, so the action may or may not have happened. Hephaestus never "
                    + "sends it again. The list leaves out a message to one person.")
    @ApiResponse(responseCode = "200", description = "A page of actions, oldest first")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<UnconfirmedActionDTO> listUnconfirmedActions(
            WorkspaceContext workspace,
            @PathVariable long connectionId,
            @RequestParam(required = false) @Nullable UUID cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return actions.list(workspace.id(), connectionId, cursor, size);
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @PostMapping("/{actionId}/checks")
    @Operation(
            operationId = "checkUnconfirmedAction",
            summary = "Ask the provider whether an action happened",
            description = "Hephaestus only reads. It records what the provider proves, and it sends nothing.")
    @ApiResponse(responseCode = "200", description = "What the provider says about the action")
    @ApiResponse(
            responseCode = "404",
            description = "The connection has no action with this ID whose outcome is unknown",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "The provider decides the outcome, which the action records. The admin changes nothing")
    public UnconfirmedActionCheckDTO checkUnconfirmedAction(
            WorkspaceContext workspace, @PathVariable long connectionId, @PathVariable UUID actionId) {
        return new UnconfirmedActionCheckDTO(actions.check(workspace.id(), connectionId, actionId));
    }
}
