package de.tum.cit.aet.hephaestus.reviews.history.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ChangeReviews;
import de.tum.cit.aet.hephaestus.reviews.history.dto.LastChangeReviewDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@RequireWorkspaceAdminMembership
@RequiredArgsConstructor
@Validated
public class PracticeReviewOutputController {
    private final ChangeReviews changes;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/connections/{connectionId}/last-change")
    @Operation(operationId = "getLastChangeReview", summary = "Show what happened to the last change on a connection")
    @ApiResponse(responseCode = "200", description = "The change and its review or the reason it did not start")
    public LastChangeReviewDTO lastChange(WorkspaceContext ws, @PathVariable @Min(1) long connectionId) {
        return changes.last(
                ws.id(), connectionId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
