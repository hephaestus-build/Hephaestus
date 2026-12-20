package de.tum.cit.aet.hephaestus.connections.consumer;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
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
@RequestMapping("/integrations/dead-letters")
@Validated
public class ConsumerDeadLetterController {
    private final ConsumerDeadLetterService service;
    private final ConsumerDeadLetterReplayService replays;

    public ConsumerDeadLetterController(ConsumerDeadLetterService service, ConsumerDeadLetterReplayService replays) {
        this.service = service;
        this.replays = replays;
    }

    @GetMapping
    @Operation(operationId = "listConsumerDeadLetters", summary = "List this workspace's dead letters")
    public CursorPageDTO<ConsumerDeadLetterDTO> list(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int size) {
        return service.listWorkspace(workspace.id(), cursor, size);
    }

    @PostMapping("/{id}/replays")
    @Operation(operationId = "replayConsumerDeadLetter", summary = "Replay a dead letter in this workspace")
    @AuditExempt(reason = "The replay row records the requesting account and completion time")
    public ConsumerDeadLetterDTO replay(WorkspaceContext workspace, @PathVariable Long id) {
        return replays.replayWorkspace(workspace.id(), id, actorId());
    }

    private static Long actorId() {
        return SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new AccessDeniedException("An account is required"));
    }
}
