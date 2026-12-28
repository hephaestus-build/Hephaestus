package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.calibration.review.dto.PracticeTestSummaryDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Trials of practices: workspace admins only (ADR 0118 decision 10). */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-trials")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class PracticeTrialController {
    private final PracticeTrialService trials;

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @AuditExempt(reason = "A trial records its requester on its review row and changes no configuration")
    @Operation(
            operationId = "startPracticeTrial",
            summary = "Try a practice on one item",
            description =
                    "Runs the practice on the item as a review does, but records no observation and sends no"
                            + " feedback. The trial counts against the workspace's AI budget. Retry with the same Idempotency-Key to read the same trial. Use a new UUID for a new trial.")
    @ApiResponse(
            responseCode = "202",
            description = "The new or existing trial",
            content = @Content(schema = @Schema(implementation = TrialDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The workspace is inactive or is busy with an update or erasure."
                    + " The work may also have changed, or the practice may now need another source.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The practice, the version or the item does not exist in this workspace",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "Hephaestus cannot try this version on this item. The problem type and the label code name"
                    + " the cause. trial-refused: trial.refused.request-conflict, trial.refused.cannot-run, trial.refused.other-kind, trial.refused.not-reviewed-by-hephaestus,"
                    + " trial.refused.unoffered-capabilities or trial.refused.uncapturable-reads. review-refused:"
                    + " review.refused.address-unknown, review.refused.trial-kind-unreadable,"
                    + " review.refused.version-not-nameable, review.refused.no-readable-version,"
                    + " review.refused.version-ended, review.refused.workspace-inactive,"
                    + " review.refused.practices-disabled, review.refused.requested-reviews-disabled,"
                    + " review.refused.practices-not-eligible, review.refused.out-of-review-scope,"
                    + " review.refused.bot-work, review.refused.commit-author-unknown,"
                    + " review.refused.commits-unreadable, review.refused.own-ai-choice or review.refused.cannot-try, which"
                    + " carries withheldReason. work-unreadable: work-unreadable.item-removed,"
                    + " work-unreadable.item-not-visible, work-unreadable.version-unavailable,"
                    + " work-unreadable.source-too-large or work-unreadable.unreadable-file-kind. Accept codes that the"
                    + " client does not know",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus could not read the work (work-unreadable): work-unreadable.source-not-ready,"
                    + " work-unreadable.capture-failed or work-unreadable.checkout-unverified. Another attempt can"
                    + " pass, and no time is known",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TrialDTO> start(
            WorkspaceContext context,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody StartTrialRequestDTO request) {
        long accountId = SecurityUtils.getCurrentAccountId().orElseThrow();
        var id = trials.start(context.id(), request, accountId, key);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(trials.get(context.id(), id, accountId));
    }

    @GetMapping("/{trialId}")
    @Operation(operationId = "getPracticeTrial", summary = "Read a trial and what it found")
    public TrialDTO get(WorkspaceContext context, @PathVariable UUID trialId) {
        return trials.get(
                context.id(), trialId, SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    @GetMapping
    @Operation(operationId = "listPracticeTests")
    public OffsetPageDTO<PracticeTestSummaryDTO> history(
            WorkspaceContext context,
            @Parameter(schema = @Schema(type = "string", pattern = "^[1-9][0-9]*$", maxLength = 19))
                    @RequestParam
                    @Min(1)
                    long practiceId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int page) {
        return trials.history(
                context.id(), practiceId, SecurityUtils.getCurrentAccountId().orElseThrow(), page);
    }
}
