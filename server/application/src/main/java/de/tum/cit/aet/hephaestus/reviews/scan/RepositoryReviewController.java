package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeSelectionLimitResponse;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestedDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewHistoryDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportItemDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportProblemDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** A review of a repository: its request, and the report that only this kind of review has. */
@WorkspaceScopedController
@Tag(name = "Practice reviews")
@TeamOnly
@ConditionalOnServerRole
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Validated
@RequestMapping("/practices/reviews")
public class RepositoryReviewController {
    private final ScanReportQueryService report;
    private final PublicApiUrls publicApiUrls;
    private final ScanExportService exports;
    private final RepositoryReviewRequestService requests;
    private final ScanReportItemsService items;

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @Operation(
            operationId = "reviewRepository",
            summary = "Review a repository",
            description = "Reviews the head of the repository's monitored default branch. The review stops when its"
                    + " cost reaches budgetUsd. One repository review runs in a workspace at a time.")
    @AuditExempt(reason = "This operation changes execution state recorded on the review, not configuration or access")
    @ApiResponse(responseCode = "202", description = "Accepted")
    public ResponseEntity<ReviewRequestedDTO> reviewRepository(
            WorkspaceContext context,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody RepositoryReviewRequestDTO request) {
        UUID reviewId =
                requests.start(context.id(), SecurityUtils.getCurrentAccountId().orElseThrow(), key, request);
        return ResponseEntity.accepted()
                .location(publicApiUrls.uri(
                        "/workspaces/{workspaceSlug}/practices/reviews/{reviewId}", context.slug(), reviewId))
                .body(new ReviewRequestedDTO(reviewId));
    }

    @GetMapping("/repository-history")
    @Operation(operationId = "getRepositoryReviewHistory", summary = "Read the last repository review that ended")
    public RepositoryReviewHistoryDTO getRepositoryReviewHistory(
            WorkspaceContext context,
            @RequestParam @Pattern(regexp = "[1-9][0-9]*") @DecimalMax("9223372036854775807") String repositoryItemId) {
        return report.history(context.id(), Long.parseLong(repositoryItemId));
    }

    @GetMapping("/{reviewId}/report")
    @Operation(operationId = "getReviewReport", summary = "Read the report of a repository review")
    @ApiResponse(responseCode = "200", description = "The report of the review")
    @PracticeSelectionLimitResponse
    public ScanReportDTO getReviewReport(WorkspaceContext context, @PathVariable UUID reviewId) {
        return report.report(context.id(), reviewId);
    }

    @GetMapping("/{reviewId}/report/items")
    @Operation(operationId = "listReviewReportItems", summary = "List the items in a review report")
    public CursorPageDTO<ScanReportItemDTO> listReviewReportItems(
            WorkspaceContext context,
            @PathVariable UUID reviewId,
            @Valid @ParameterObject ScanReportItemFilterParams filter) {
        return items.items(context.id(), reviewId, filter.getCursor(), filter.getSize(), filter.filter());
    }

    @GetMapping("/{reviewId}/report/problems")
    @Operation(operationId = "listReviewReportProblems", summary = "List the problems in a review report")
    @ApiResponse(responseCode = "200", description = "A page of problems in the report")
    @PracticeSelectionLimitResponse
    public CursorPageDTO<ScanReportProblemDTO> listReviewReportProblems(
            WorkspaceContext context,
            @PathVariable UUID reviewId,
            @Valid @ParameterObject ScanReportProblemFilterParams filter) {
        return items.problems(context.id(), reviewId, filter.getCursor(), filter.getSize(), filter.filter());
    }

    @RateLimited(RateLimit.FILE_EXPORT)
    @GetMapping(value = "/{reviewId}/report/sarif", produces = "application/sarif+json")
    @Operation(operationId = "exportReviewSarif", summary = "Export a review report as SARIF")
    @ApiResponse(
            responseCode = "200",
            description = "SARIF report",
            content =
                    @Content(
                            mediaType = "application/sarif+json",
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "409",
            description = "The review has not finished, or its repository source is unavailable",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @PracticeSelectionLimitResponse
    public ResponseEntity<byte[]> exportReviewSarif(WorkspaceContext context, @PathVariable UUID reviewId) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/sarif+json"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"hephaestus-review-" + reviewId + ".sarif\"")
                .body(exports.sarif(
                        context.id(),
                        reviewId,
                        SecurityUtils.getCurrentAccountId().orElseThrow()));
    }
}
