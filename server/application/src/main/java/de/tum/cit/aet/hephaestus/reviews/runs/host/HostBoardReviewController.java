package de.tum.cit.aet.hephaestus.reviews.runs.host;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.reviews.requests.host.dto.HostBoardReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.host.dto.HostBoardReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.runs.host.dto.HostBoardReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.host.dto.HostBoardReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.host.dto.HostWorkflowChoiceDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.BoardReviewReads;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

/**
 * An editor host asks for a review of a board and reads the board's reviews and feedback, in a workspace:
 * {@code /workspaces/{workspaceSlug}/host/...}. The host chain has checked the session, the membership and the current
 * slug before a handler runs, and the services check the membership again. The request route holds
 * no transaction, because a review request pins its item outside one.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostBoardReviewController {
    private static final String UNKNOWN_WORKSPACE = "No such workspace for this session (unknown-workspace)";

    private final BoardReviewRequestService requests;
    private final BoardReviewReads reads;

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/workflows")
    @Operation(
            operationId = "listHostWorkflows",
            summary = "List the Workflows for a review of a board",
            description = "The Workflows of the workspace that can review a captured board now. Empty"
                    + " when the workspace has none.")
    @ApiResponse(responseCode = "200", description = "The Workflows", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = UNKNOWN_WORKSPACE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<HostWorkflowChoiceDTO> workflows(WorkspaceContext workspace) {
        return requests.choices(workspace.id()).stream()
                .map(choice -> new HostWorkflowChoiceDTO(choice.key(), choice.name()))
                .toList();
    }

    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PostMapping("/reviews")
    @Operation(
            operationId = "requestHostBoardReview",
            summary = "Ask for a review of a board you sent",
            description =
                    "Asks for the review of a version that the member submitted here, with the Workflows that the"
                            + " member chose. Each version has one review for each set of Workflow versions: a repeat returns"
                            + " that review, and a review that failed, stopped partway or was cancelled can be asked for again.")
    @ApiResponse(responseCode = "200", description = "The review of the version", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = UNKNOWN_WORKSPACE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "The version changed or the workspace was busy while the request ran, so no review was started",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "Nothing was started. The problem type (review-refused or work-unreadable) and the label code"
                    + " name the cause: review.refused.no-ai-choice when the member has not chosen yet which AI may"
                    + " work with them, review.refused.no-allowed-ai when their choice allows none of the review models"
                    + " that are ready, review.refused.own-ai-choice when they chose no AI,"
                    + " review.refused.board-reviews-off when the workspace takes no board reviews,"
                    + " review.refused.version-not-available, review.refused.practices-not-eligible, or another."
                    + " Accept codes that the client does not know",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "The member's review requests or the workspace's AI budget are used up. Retry-After, where"
                    + " present, says when to ask again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description =
                    "No review model is available now, or Hephaestus could not read the version. Another attempt can"
                            + " pass, and no time is known",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostBoardReviewStartedDTO request(
            WorkspaceContext workspace, @Valid @RequestBody HostBoardReviewRequestDTO body) {
        return new HostBoardReviewStartedDTO(
                requests.request(PersonAct.fromPrincipal(), workspace.id(), body.versionId(), body.workflows()));
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/boards/{boardKey}/reviews")
    @Operation(
            operationId = "listHostBoardReviews",
            summary = "List the reviews of a board",
            description =
                    "The newest reviews of the board, the newest first, whoever asked for them. The editor made the"
                            + " key and keeps it on the board, so a member who has it opened the board. The list is empty for a"
                            + " board without a review and for an unknown key.")
    @ApiResponse(responseCode = "200", description = "The reviews", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = UNKNOWN_WORKSPACE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<HostBoardReviewSummaryDTO> boardReviews(
            WorkspaceContext workspace,
            @Parameter(description = "The random key that the editor keeps on the board") @PathVariable UUID boardKey) {
        return reads.list(PersonAct.fromPrincipal(), workspace.id(), boardKey).stream()
                .map(HostBoardReviewSummaryDTO::from)
                .toList();
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/boards/{boardKey}/reviews/{reviewId}")
    @Operation(
            operationId = "getHostBoardReview",
            summary = "Read a review of a board",
            description =
                    "The review with its feedback, its checks and its findings. A review of another board is unknown here.")
    @ApiResponse(responseCode = "200", description = "The review", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such workspace for this session (unknown-workspace), or no such review of the board",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostBoardReviewDTO boardReview(
            WorkspaceContext workspace,
            @Parameter(description = "The random key that the editor keeps on the board") @PathVariable UUID boardKey,
            @PathVariable UUID reviewId) {
        return reads.read(PersonAct.fromPrincipal(), workspace.id(), boardKey, reviewId)
                .map(HostBoardReviewDTO::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This board has no such review."));
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/boards/{boardKey}/reviews/{reviewId}/checks/{checkId}/evidence/{index}")
    @Operation(operationId = "getBoardEvidence", summary = "Open a cited section of the board in the editor")
    public ResponseEntity<EvidencePiece> evidence(
            WorkspaceContext workspace,
            @PathVariable UUID boardKey,
            @PathVariable UUID reviewId,
            @PathVariable UUID checkId,
            @PathVariable int index) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reads.evidence(PersonAct.fromPrincipal(), workspace.id(), boardKey, reviewId, checkId, index));
    }
}
