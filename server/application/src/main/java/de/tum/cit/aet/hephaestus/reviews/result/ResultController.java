package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

// Membership alone is insufficient: the list is the authenticated developer's, and ResultReaders decides on one result.
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/results")
@Tag(name = "Practice Results", description = "Read-only access to practice evaluation results")
@RequiredArgsConstructor
@Validated
public class ResultController {

    private final ResultQueryService resultQueryService;
    private final OpenEvidence evidence;

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping
    @Operation(
            operationId = "listOwnResults",
            summary = "List results for current developer",
            description = "Paginated results for the authenticated developer with optional filters")
    @ApiResponse(responseCode = "200", description = "Paginated results returned")
    public ResponseEntity<OffsetPageDTO<ResultListDTO>> listResults(
            WorkspaceContext workspaceContext, @Valid @ParameterObject ResultFeedFilterParams filter) {
        Pageable pageable = filter.pageable();

        Page<ResultListDTO> practiceResults =
                resultQueryService.listOwnResults(workspaceContext.id(), filter.toQuery(), pageable);
        return ResponseEntity.ok(OffsetPageDTO.from(practiceResults));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{resultId}")
    @Operation(operationId = "getOwnResult", summary = "Get result detail")
    @ApiResponse(
            responseCode = "200",
            description = "Result detail returned",
            content = @Content(schema = @Schema(implementation = ResultDetailDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Result not found, or the current user may not read it",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<ResultDetailDTO> getPracticeResult(
            WorkspaceContext workspaceContext, @PathVariable UUID resultId) {
        var result = resultQueryService.result(workspaceContext.id(), resultId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ResultPieces(evidence, workspaceContext.id(), resultId).open(result));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{resultId}/evidence/{piece}")
    @Operation(operationId = "getOwnEvidence", summary = "Open one piece of evidence from your result")
    public ResponseEntity<EvidencePiece> evidence(
            WorkspaceContext workspace,
            @PathVariable UUID resultId,
            @PathVariable OpenEvidence.Piece piece,
            @RequestParam(defaultValue = "0") int index,
            @RequestParam(required = false) @Nullable UUID problemId,
            @RequestParam(defaultValue = "false") boolean discussion) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(evidence.own(workspace.id(), resultId, piece, index, problemId, discussion));
    }
}
