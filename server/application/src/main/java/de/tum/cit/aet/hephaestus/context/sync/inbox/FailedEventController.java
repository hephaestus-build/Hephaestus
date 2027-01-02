package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequireAtLeastWorkspaceAdmin
@RequestMapping("/failed-events")
@Validated
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this workspace",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class FailedEventController {
    private final FailedEventService service;
    private final FailedEventReplayService replays;

    public FailedEventController(FailedEventService service, FailedEventReplayService replays) {
        this.service = service;
        this.replays = replays;
    }

    @GetMapping
    @Operation(operationId = "listFailedEvents", summary = "List this workspace's failed events")
    @ApiResponse(responseCode = "200", description = "A page of failed events, oldest first")
    @ApiResponse(
            responseCode = "400",
            description = "The cursor is not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The workspace does not exist, or the account cannot open it",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<FailedEventDTO> list(
            WorkspaceContext workspace,
            @Parameter(description = "Whether to list the closed events instead of the open ones")
                    @RequestParam(defaultValue = "false")
                    boolean closed,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return service.listWorkspace(workspace.id(), closed, cursor, size);
    }

    @RateLimitExempt(reason = "queues one stored event, which must fail again before anyone can replay it again")
    @PostMapping("/{id}/replays")
    @Operation(operationId = "replayFailedEvent", summary = "Replay a failed event in this workspace")
    @ApiResponse(responseCode = "200", description = "The failed event, which waits to be processed again")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no failed event with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "The replay row records the requesting account and completion time")
    public FailedEventDTO replay(WorkspaceContext workspace, @PathVariable Long id) {
        return replays.replayWorkspace(workspace.id(), id, actorId());
    }

    @PutMapping("/{id}/closure")
    @Operation(
            operationId = "closeFailedEvent",
            summary = "Close a failed event in this workspace",
            description = "Use it when nobody will replay the event. It leaves the list of open events and no longer "
                    + "counts as a problem. Hephaestus deletes it after the usual time.")
    @ApiResponse(responseCode = "200", description = "The closed event")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no failed event with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "The event records the reason, the account and the time")
    public FailedEventDTO close(
            WorkspaceContext workspace, @PathVariable Long id, @Valid @RequestBody CloseFailedEventDTO body) {
        return service.closeWorkspace(workspace.id(), id, body.reason(), actorId());
    }

    @DeleteMapping("/{id}/closure")
    @Operation(operationId = "reopenFailedEvent", summary = "Put a closed event back in the list")
    @ApiResponse(responseCode = "200", description = "The failed event, which is open again")
    @ApiResponse(
            responseCode = "404",
            description = "The workspace has no failed event with this ID",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @AuditExempt(reason = "The event is as it was before someone closed it")
    @RecentSignInExempt(reason = "puts an event back in the list; an admin can close it again")
    public FailedEventDTO reopen(WorkspaceContext workspace, @PathVariable Long id) {
        return service.reopenWorkspace(workspace.id(), id);
    }

    private static Long actorId() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
    }
}
