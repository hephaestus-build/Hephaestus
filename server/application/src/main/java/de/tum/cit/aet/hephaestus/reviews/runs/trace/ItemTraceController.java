package de.tum.cit.aet.hephaestus.reviews.runs.trace;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.dto.ItemTraceDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/items")
@Tag(name = "Practice review trace")
@RequiredArgsConstructor
public class ItemTraceController {
    private final ItemTraceQueryService query;
    private final OwnItemTraceQueryService own;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{itemId}/trace")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "getItemTrace", summary = "Trace reviews of an item")
    public ItemTraceDTO trace(WorkspaceContext ws, @PathVariable long itemId) {
        return query.trace(ws.id(), itemId);
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/{itemId}/own-trace")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "getOwnItemTrace", summary = "Trace your checks from an item review")
    public FollowedItemTraceDTO own(WorkspaceContext ws, @PathVariable long itemId, @RequestParam UUID reviewId) {
        return own.followed(ws.id(), itemId, reviewId);
    }
}
