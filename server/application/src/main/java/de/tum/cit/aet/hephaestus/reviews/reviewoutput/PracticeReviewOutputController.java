package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeSelectionLimitResponse;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.CreateResultMarkRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.RemoveResultMarkRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ResultMarkDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewLineageDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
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
    private final ReviewResultQueryService query;
    private final ReviewResultDetails details;
    private final ResultMarkService marks;
    private final ResultPresentation presentation;
    private final ReviewLineageService lineage;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/results")
    @Operation(operationId = "listReviewResults", summary = "List review results")
    @ApiResponse(responseCode = "200", description = "A page of results")
    @PracticeSelectionLimitResponse
    public OffsetPageDTO<ReviewResultDTO> list(
            WorkspaceContext ws,
            @Valid @ParameterObject ReviewResultFilterParams filter,
            @RequestParam(defaultValue = "NEWEST") ResultSort sort,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(query.list(ws.id(), filter.toFilter(), sort, PageRequest.of(page, size)));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/results/{resultId}")
    @ApiResponse(responseCode = "200", description = "The result")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewResult", summary = "Get a review result")
    public ReviewResultDetailDTO result(WorkspaceContext ws, @PathVariable UUID resultId) {
        return details.result(
                ws.id(), resultId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/problems")
    @Operation(
            operationId = "listReviewProblems",
            summary = "List review problems",
            description = "Problems are ordered by when their result was recorded, newest first unless sort is OLDEST.")
    @ApiResponse(responseCode = "200", description = "A page of problems")
    @PracticeSelectionLimitResponse
    public OffsetPageDTO<ReviewProblemDTO> problems(
            WorkspaceContext ws,
            @Valid @ParameterObject ReviewProblemFilterParams filter,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(query.listProblems(
                ws.id(), filter.toResultFilter(), filter.toProblemFilter(), PageRequest.of(page, size)));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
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

    @GetMapping("/results/{resultId}/marks")
    @ApiResponse(responseCode = "200", description = "The result's marks")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "listResultMarks", summary = "List the marks on a result")
    public List<ResultMarkDTO> marks(WorkspaceContext ws, @PathVariable UUID resultId) {
        return query.marks(ws.id(), resultId).stream()
                .map(m -> presentation.mark(ws.id(), m))
                .toList();
    }

    @PostMapping("/results/{resultId}/marks")
    @AuditExempt(reason = "The result mark records the actor and reason")
    @Operation(operationId = "createResultMark", summary = "Mark a result")
    @ApiResponse(responseCode = "201", description = "Created")
    public ResponseEntity<ResultMarkDTO> createMark(
            WorkspaceContext ws, @PathVariable UUID resultId, @Valid @RequestBody CreateResultMarkRequestDTO request) {
        var m = marks.createAsStaff(
                ws.id(),
                resultId,
                request.kind(),
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                request.reason());
        return ResponseEntity.status(201).body(presentation.mark(ws.id(), m));
    }

    @RecentSignInExempt(reason = "removes a mark and keeps its record; marking the result again reverses the effect")
    @DeleteMapping("/results/{resultId}/marks/{markId}")
    @AuditExempt(reason = "The result mark records removal, actor and reason")
    @Operation(operationId = "removeResultMark", summary = "Remove a result mark")
    public ResultMarkDTO removeMark(
            WorkspaceContext ws,
            @PathVariable UUID resultId,
            @PathVariable UUID markId,
            @Valid @RequestBody RemoveResultMarkRequestDTO request) {
        return presentation.mark(
                ws.id(),
                marks.remove(
                        ws.id(),
                        resultId,
                        markId,
                        SecurityUtils.getCurrentAccountId().orElseThrow(),
                        request.reason()));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/lineage")
    @ApiResponse(responseCode = "200", description = "The lineage")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "getReviewLineage", summary = "Trace an item, review, result, problem or feedback")
    public ReviewLineageDTO lineage(WorkspaceContext ws, @Valid @ParameterObject ReviewLineageFilterParams filter) {
        return lineage.graph(
                ws.id(), filter, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
