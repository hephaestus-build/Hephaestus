package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.dto.CreateFeedbackDecisionRequestDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.dto.FeedbackDecisionDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCheckDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.ReviewFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.ReviewFeedbackDetailDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final FeedbackDecisionService decisions;
    private final FeedbackStoreService store;

    @GetMapping("/feedback")
    @Operation(operationId = "listReviewFeedback")
    public OffsetPageDTO<ReviewFeedbackDTO> list(
            WorkspaceContext workspace,
            @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(reader.list(workspace.id(), filter, PageRequest.of(page, size)));
    }

    @GetMapping("/feedback/locations")
    @Operation(operationId = "countReviewFeedbackByLocation")
    public List<ReasonCountDTO> locations(
            WorkspaceContext workspace, @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter) {
        return reader.locations(workspace.id(), filter);
    }

    @GetMapping("/feedback/reasons")
    @Operation(operationId = "countReviewFeedbackByReason")
    public List<ReasonCountDTO> reasons(
            WorkspaceContext workspace, @Valid @ParameterObject @ModelAttribute FeedbackQueryFilter filter) {
        return reader.reasons(workspace.id(), filter);
    }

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
        return reader.detail(workspace.id(), feedbackId);
    }

    @GetMapping("/feedback/{feedbackId}/decisions")
    @ApiResponse(responseCode = "200", description = "The feedback's decision history")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "listFeedbackDecisions")
    public List<FeedbackDecisionDTO> decisions(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        return reader.decisionHistory(workspace.id(), feedbackId);
    }

    @AuditExempt(reason = "Feedback decisions retain the actor, note and timestamp")
    @PostMapping("/feedback/{feedbackId}/decisions")
    @Operation(operationId = "createFeedbackDecision")
    @ApiResponse(responseCode = "201", description = "Feedback decision recorded")
    public ResponseEntity<FeedbackDecisionDTO> decide(
            WorkspaceContext workspace,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody CreateFeedbackDecisionRequestDTO request) {
        reader.requireShown(workspace.id(), feedbackId);
        var outcome = decisions.decide(
                workspace.id(),
                feedbackId,
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                new FeedbackDecisionInput(request.action(), request.reasonCode(), request.note()));
        var saved = reader.decisionHistory(workspace.id(), feedbackId).stream()
                .filter(row -> row.id().equals(outcome.decisionId()))
                .findFirst()
                .orElseThrow();
        return ResponseEntity.status(201).body(saved);
    }

    @AuditExempt(reason = "Retry retains the physical write fences and send attempt history")
    @RateLimited(RateLimit.START_WORK)
    @PostMapping("/feedback/{feedbackId}/retry")
    @Operation(operationId = "retryFeedback")
    @ApiResponse(responseCode = "202", description = "Feedback retry accepted")
    public ResponseEntity<ReviewFeedbackDetailDTO> retry(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        reader.requireShown(workspace.id(), feedbackId);
        store.retry(
                workspace.id(), feedbackId, SecurityUtils.getCurrentAccountId().orElseThrow());
        return ResponseEntity.accepted().body(reader.detail(workspace.id(), feedbackId));
    }

    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "FEEDBACK_DELIVERY_RECHECK")
    @RateLimited(RateLimit.START_WORK)
    @PostMapping("/feedback/{feedbackId}/recheck")
    @Operation(operationId = "recheckFeedbackDelivery")
    @ApiResponse(responseCode = "202", description = "Feedback delivery recheck accepted")
    public ResponseEntity<ReviewFeedbackDetailDTO> recheck(WorkspaceContext workspace, @PathVariable UUID feedbackId) {
        reader.requireShown(workspace.id(), feedbackId);
        store.recheck(
                workspace.id(), feedbackId, SecurityUtils.getCurrentAccountId().orElseThrow());
        return ResponseEntity.accepted().body(reader.detail(workspace.id(), feedbackId));
    }

    @GetMapping("/{reviewId}/feedback-checks")
    @ApiResponse(responseCode = "200", description = "The review's feedback checks")
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "listReviewFeedbackChecks")
    public List<FeedbackCheckDTO> checks(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return reader.reviewChecks(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }
}
