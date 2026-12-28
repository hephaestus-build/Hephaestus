package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.MemberReviewActivityDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.MyReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewedWorkDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequiredArgsConstructor
public class MyReviewsController {
    private final MyReviewsQueryService reviews;
    private final ReviewedWorkService work;

    @GetMapping("/reviewed-work/members")
    @RequireWorkspaceAdminMembership
    @Operation(operationId = "listMemberReviewActivity", summary = "List reviews of current members’ work in a period")
    public List<MemberReviewActivityDTO> coverage(
            WorkspaceContext workspace, @RequestParam Instant from, @RequestParam Instant to) {
        return work.coverage(workspace.id(), from, to);
    }

    @GetMapping("/reviewed-work")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listReviewedWork",
            summary = "List work with the latest review for you or a workspace member")
    public CursorPageDTO<ReviewedWorkDTO> work(
            WorkspaceContext workspace,
            @Parameter(schema = @Schema(type = "string")) @RequestParam(required = false) @Positive @Nullable
                    Long personId,
            @Parameter(description = "Show each review of this item", schema = @Schema(type = "string"))
                    @RequestParam(required = false)
                    @Positive
                    @Nullable
                    Long itemId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return work.list(workspace.id(), personId, itemId, cursor, size);
    }

    @GetMapping("/my-reviews")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listMyReviews", summary = "List reviews of your work, including reviews in progress")
    public CursorPageDTO<MyReviewDTO> list(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        return reviews.list(workspace.id(), cursor, size);
    }
}
