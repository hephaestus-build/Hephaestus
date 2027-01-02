package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.CreateReviewBatchRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.ReviewBatchDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.UpdateReviewBatchStatusRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/review-batches")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
public class ReviewBatchController {
    private final ReviewBatchService batches;

    @GetMapping
    @Operation(operationId = "listReviewBatches", summary = "List review batches")
    public OffsetPageDTO<ReviewBatchDTO> list(
            WorkspaceContext ws,
            @RequestParam(required = false) @Nullable ReviewBatchOrigin origin,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return OffsetPageDTO.from(batches.list(ws, origin, PageRequest.of(page, size)));
    }

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @Operation(
            operationId = "createReviewBatch",
            summary = "Create a review batch",
            description =
                    "Send a new UUID in Idempotency-Key for each estimate. Retry with the same key and input to receive the original estimate.")
    @ApiResponse(
            responseCode = "409",
            description = "The estimate for this key is still in progress",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The key belongs to another request",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "201", description = "Created")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_BATCH")
    public ResponseEntity<ReviewBatchDTO> create(
            WorkspaceContext ws,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody CreateReviewBatchRequestDTO input) {
        return ResponseEntity.status(201).body(batches.create(ws, key, input));
    }

    @RateLimitExempt(
            reason = "a stop must always work, and a batch that starts or resumes keeps the items of its creation")
    @PatchMapping("/{batchId}/status")
    @Operation(operationId = "updateReviewBatchStatus", summary = "Pause, resume or cancel a review batch")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_BATCH")
    public ReviewBatchDTO status(
            WorkspaceContext ws,
            @PathVariable UUID batchId,
            @Valid @RequestBody UpdateReviewBatchStatusRequestDTO input,
            @RequestHeader(value = "If-Match", required = false) @Nullable String etag) {
        return batches.updateStatus(ws, batchId, input, etag == null ? null : EntityTagPrecondition.parse(etag));
    }
}
