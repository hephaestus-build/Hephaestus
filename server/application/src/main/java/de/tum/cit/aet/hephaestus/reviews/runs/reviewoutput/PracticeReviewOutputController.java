package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckFilterParams;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.CheckMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.CreateCheckMarkRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto.RemoveCheckMarkRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewProblemFilterParams;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.ChangeReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.PracticeSelectionLimitResponse;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.LastChangeReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewLineageDTO;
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
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@RequireWorkspaceAdminMembership
@RequiredArgsConstructor
@Validated
public class PracticeReviewOutputController {
    private final ReviewCheckQueryService query;
    private final ReviewCheckDetails details;
    private final CheckMarkService marks;
    private final CheckPresentation presentation;
    private final ReviewLineageService lineage;
    private final ChangeReviews changes;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/connections/{connectionId}/last-change")
    @Operation(operationId = "getLastChangeReview", summary = "Show what happened to the last change on a connection")
    @ApiResponse(responseCode = "200", description = "The change and its review or the reason it did not start")
    public LastChangeReviewDTO lastChange(WorkspaceContext ws, @PathVariable @Min(1) long connectionId) {
        return changes.last(
                ws.id(), connectionId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/checks")
    @Operation(operationId = "listReviewChecks", summary = "List review checks")
    @ApiResponse(responseCode = "200", description = "A page of checks")
    @PracticeSelectionLimitResponse
    public OffsetPageDTO<ReviewCheckDTO> list(
            WorkspaceContext ws,
            @Valid @ParameterObject ReviewCheckFilterParams filter,
            @RequestParam(defaultValue = "NEWEST") CheckSort sort,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(query.list(ws.id(), filter.toFilter(), sort, PageRequest.of(page, size)));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/checks/{checkId}")
    @ApiResponse(responseCode = "200", description = "The check")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewCheck", summary = "Get a review check")
    public ReviewCheckDetailDTO check(WorkspaceContext ws, @PathVariable UUID checkId) {
        return details.check(
                ws.id(), checkId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/problems")
    @Operation(
            operationId = "listReviewProblems",
            summary = "List review problems",
            description = "Problems are ordered by when their check was recorded, newest first unless sort is OLDEST.")
    @ApiResponse(responseCode = "200", description = "A page of problems")
    @PracticeSelectionLimitResponse
    public OffsetPageDTO<ReviewProblemDTO> problems(
            WorkspaceContext ws,
            @Valid @ParameterObject ReviewProblemFilterParams filter,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(query.listProblems(
                ws.id(), filter.toCheckFilter(), filter.toProblemFilter(), PageRequest.of(page, size)));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/problems/{problemId}")
    @ApiResponse(responseCode = "200", description = "The problem")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewProblem", summary = "Get a review problem")
    public ReviewProblemDetailDTO problem(WorkspaceContext ws, @PathVariable UUID problemId) {
        return details.problem(
                ws.id(), problemId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping("/checks/{checkId}/marks")
    @ApiResponse(responseCode = "200", description = "The check's marks")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "listCheckMarks", summary = "List the marks on a check")
    public List<CheckMarkDTO> marks(WorkspaceContext ws, @PathVariable UUID checkId) {
        return query.marks(ws.id(), checkId).stream()
                .map(m -> presentation.mark(ws.id(), m))
                .toList();
    }

    @PostMapping("/checks/{checkId}/marks")
    @AuditExempt(reason = "The check mark records the actor and reason")
    @Operation(operationId = "createCheckMark", summary = "Mark a check")
    @ApiResponse(responseCode = "201", description = "Created")
    public ResponseEntity<CheckMarkDTO> createMark(
            WorkspaceContext ws, @PathVariable UUID checkId, @Valid @RequestBody CreateCheckMarkRequestDTO request) {
        var m = marks.createAsStaff(
                ws.id(),
                checkId,
                request.kind(),
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                request.reason());
        return ResponseEntity.status(201).body(presentation.mark(ws.id(), m));
    }

    @RecentSignInExempt(reason = "removes a mark and keeps its record; marking the check again reverses the effect")
    @DeleteMapping("/checks/{checkId}/marks/{markId}")
    @AuditExempt(reason = "The check mark records removal, actor and reason")
    @Operation(operationId = "removeCheckMark", summary = "Remove a check mark")
    public CheckMarkDTO removeMark(
            WorkspaceContext ws,
            @PathVariable UUID checkId,
            @PathVariable UUID markId,
            @Valid @RequestBody RemoveCheckMarkRequestDTO request) {
        return presentation.mark(
                ws.id(),
                marks.remove(
                        ws.id(),
                        checkId,
                        markId,
                        SecurityUtils.getCurrentAccountId().orElseThrow(),
                        request.reason()));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/lineage")
    @ApiResponse(responseCode = "200", description = "The lineage")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewLineage", summary = "Trace an item, review, check, problem or feedback")
    public ReviewLineageDTO lineage(WorkspaceContext ws, @Valid @ParameterObject ReviewLineageFilterParams filter) {
        return lineage.graph(
                ws.id(), filter, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
