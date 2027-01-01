package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work")
@RequiredArgsConstructor
public class AdmittedWorkController {
    private final AdmittedWorkService work;

    @GetMapping("/items/{itemId}/history")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getWorkHistory", summary = "Read earlier events and replies on one item")
    public CursorPageDTO<SourceOccurrenceDTO> history(
            WorkspaceContext workspace, @PathVariable String itemId, @RequestParam(defaultValue = "0") String cursor) {
        return work.history(workspace.id(), PersonAct.fromPrincipal(), itemId, cursor);
    }

    @GetMapping("/items/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getWorkItem", summary = "Read one item and its related work")
    public AdmittedWorkDetailDTO getWorkItem(WorkspaceContext workspace, @PathVariable String itemId) {
        return work.detail(workspace.id(), PersonAct.fromPrincipal(), itemId);
    }
}
