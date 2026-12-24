package de.tum.cit.aet.hephaestus.reviews.project;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostLatestPrivateReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostLatestPrivateReviewDTO.HostPrivateReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPracticeChoiceDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.PrivateReviewReads;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * An editor host asks for and reads a member's private review of a board, in a workspace and without a team project:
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
public class HostPrivateReviewController {
    private static final String UNKNOWN_WORKSPACE = "No such workspace for this session (unknown-workspace)";

    private final PrivateReviewRequestService requests;
    private final PrivateReviewReads reads;

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/practices")
    @Operation(
            operationId = "listHostPractices",
            summary = "List the practices for a private review of a board",
            description = "The practices of the workspace that Hephaestus can review a captured board with now. Empty"
                    + " when the workspace has none.")
    @ApiResponse(responseCode = "200", description = "The practices", useReturnTypeSchema = true)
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
    public List<HostPracticeChoiceDTO> practices(WorkspaceContext workspace) {
        return requests.choices(workspace.id()).stream()
                .map(choice -> new HostPracticeChoiceDTO(choice.practiceId(), choice.name()))
                .toList();
    }

    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PostMapping("/reviews")
    @Operation(
            operationId = "requestHostPrivateReview",
            summary = "Ask for a private review of a board you captured",
            description =
                    "Asks for the review of a version that the member submitted here, with the practices that the"
                            + " member chose. Each version has one review for each set of practice versions: a repeat returns"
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
                    + " work with them, review.refused.no-in-house-ai when they allow only AI that the organization"
                    + " runs and none is ready, review.refused.own-ai-choice when they chose no AI,"
                    + " review.refused.team-ai-not-permitted when the workspace lets no AI read shared work,"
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
    public HostPrivateReviewStartedDTO request(
            WorkspaceContext workspace, @Valid @RequestBody HostPrivateReviewRequestDTO body) {
        return new HostPrivateReviewStartedDTO(
                requests.request(PersonAct.fromPrincipal(), workspace.id(), body.versionId(), body.practiceIds()));
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/reviews/{reviewId}")
    @Operation(
            operationId = "getHostPrivateReview",
            summary = "Read your private review of a board",
            description = "The review and its observations. Only the member who asked for the review reads it. For"
                    + " everyone else, an administrator too, it is an unknown review.")
    @ApiResponse(responseCode = "200", description = "The review and its observations", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description =
                    "No such workspace for this session (unknown-workspace), or no private review of this account",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostPrivateReviewDTO review(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return reads.read(PersonAct.fromPrincipal(), workspace.id(), reviewId)
                .map(HostPrivateReviewDTO::from)
                .orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "You have no private review with this id."));
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/latest-review")
    @Operation(
            operationId = "getHostLatestPrivateReview",
            summary = "Find your latest private review of a board",
            description = "The editor made the key and keeps it on the captured node. The answer has no review for a"
                    + " board without one, for an unknown key and for another member's key, and is the same for each.")
    @ApiResponse(responseCode = "200", description = "The latest review, if any", useReturnTypeSchema = true)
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
    public HostLatestPrivateReviewDTO latestReview(
            WorkspaceContext workspace,
            @Parameter(description = "The key that the submission carried") @RequestParam UUID source) {
        return new HostLatestPrivateReviewDTO(reads.latest(PersonAct.fromPrincipal(), workspace.id(), source)
                .map(review -> new HostPrivateReviewSummaryDTO(review.reviewId(), review.requestedAt()))
                .orElse(null));
    }
}
