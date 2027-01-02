package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedFilterParams;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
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

// Membership alone is insufficient: the list is the authenticated developer's, and CheckReaders decides on one check.
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/checks")
@Tag(name = "Practice Checks", description = "Read-only access to practice evaluation checks")
@RequiredArgsConstructor
@Validated
public class CheckController {

    private final CheckQueryService checkQueryService;
    private final OpenEvidence evidence;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            operationId = "listOwnChecks",
            summary = "List checks for current developer",
            description = "Paginated checks for the authenticated developer with optional filters")
    @ApiResponse(responseCode = "200", description = "Paginated checks returned")
    public ResponseEntity<OffsetPageDTO<CheckListDTO>> listChecks(
            WorkspaceContext workspaceContext, @Valid @ParameterObject CheckFeedFilterParams filter) {
        Pageable pageable = filter.pageable();

        Page<CheckListDTO> practiceChecks =
                checkQueryService.listOwnChecks(workspaceContext.id(), filter.toQuery(), pageable);
        return ResponseEntity.ok(OffsetPageDTO.from(practiceChecks));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{checkId}")
    @Operation(operationId = "getOwnCheck", summary = "Get check detail")
    @ApiResponse(
            responseCode = "200",
            description = "Check detail returned",
            content = @Content(schema = @Schema(implementation = CheckDetailDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Check not found, or the current user may not read it",
            content = @Content(schema = @Schema(hidden = true)))
    public ResponseEntity<CheckDetailDTO> getPracticeCheck(
            WorkspaceContext workspaceContext, @PathVariable UUID checkId) {
        var check = checkQueryService.check(workspaceContext.id(), checkId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CheckPieces(evidence, workspaceContext.id(), checkId).open(check));
    }

    @RateLimited(RateLimit.PROVIDER_CALL)
    @GetMapping("/{checkId}/evidence/{piece}")
    @Operation(operationId = "getOwnEvidence", summary = "Open one piece of evidence from your check")
    public ResponseEntity<EvidencePiece> evidence(
            WorkspaceContext workspace,
            @PathVariable UUID checkId,
            @PathVariable OpenEvidence.Piece piece,
            @RequestParam(defaultValue = "0") int index,
            @RequestParam(required = false) @Nullable UUID problemId,
            @RequestParam(defaultValue = "false") boolean discussion) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(evidence.own(workspace.id(), checkId, piece, index, problemId, discussion));
    }
}
