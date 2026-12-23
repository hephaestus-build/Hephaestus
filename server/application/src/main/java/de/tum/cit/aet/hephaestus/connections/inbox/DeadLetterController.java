package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequireAtLeastWorkspaceAdmin
@RequestMapping("/dead-letters")
@Validated
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class DeadLetterController {
    private final DeadLetterService service;
    private final DeadLetterReplayService replays;

    public DeadLetterController(DeadLetterService service, DeadLetterReplayService replays) {
        this.service = service;
        this.replays = replays;
    }

    @GetMapping
    @Operation(operationId = "listDeadLetters", summary = "List this workspace's dead letters")
    @ApiResponse(responseCode = "200", description = "A page of dead letters, oldest first")
    @ApiResponse(
            responseCode = "400",
            description = "The cursor is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<DeadLetterDTO> list(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return service.listWorkspace(workspace.id(), cursor, size);
    }

    @RateLimitExempt(reason = "queues one stored event, which must fail again before anyone can replay it again")
    @PostMapping("/{id}/replays")
    @Operation(operationId = "replayDeadLetter", summary = "Replay a dead letter in this workspace")
    @ApiResponse(responseCode = "200", description = "The dead letter, which waits to be processed again")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no dead letter with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "The replay row records the requesting account and completion time")
    public DeadLetterDTO replay(WorkspaceContext workspace, @PathVariable Long id) {
        return replays.replayWorkspace(workspace.id(), id, actorId());
    }

    private static Long actorId() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
    }
}
