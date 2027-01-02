package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDestinationCountDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@RequireWorkspaceAdminMembership
@RequestMapping("/practices/reviews")
@RequiredArgsConstructor
@Validated
public class FeedbackReviewController {
    private final FeedbackReadService reader;
    private final CheckReaders readers;

    private ReviewFeedbackDetailDTO read(long workspaceId, UUID feedbackId) {
        return readers.withQuotes(workspaceId, account(), access -> reader.detail(workspaceId, feedbackId, access));
    }

    private static long account() {
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/feedback")
    @Operation(operationId = "listReviewFeedback")
    public OffsetPageDTO<ReviewFeedbackDTO> list(
            WorkspaceContext workspace,
            @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(reader.list(workspace.id(), filter, PageRequest.of(page, size)));
    }

    @GetMapping("/feedback/destinations")
    @Operation(operationId = "countReviewFeedbackByDestination")
    public List<FeedbackDestinationCountDTO> destinations(
            WorkspaceContext workspace, @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter) {
        return reader.destinations(workspace.id(), filter);
    }

    @GetMapping("/feedback/reasons")
    @Operation(operationId = "countReviewFeedbackByReason")
    public List<ReasonCountDTO> reasons(
            WorkspaceContext workspace, @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter) {
        // The list holds only delivered feedback, and delivered feedback has no reason.
        return List.of();
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/feedback/{feedbackId}")
    @ApiResponse(responseCode = "200", description = "The feedback")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewFeedback")
    public ReviewFeedbackDetailDTO detail(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        return read(workspace.id(), feedbackId);
    }
}
