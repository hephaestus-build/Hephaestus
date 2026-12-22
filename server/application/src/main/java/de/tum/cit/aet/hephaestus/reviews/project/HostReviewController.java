package de.tum.cit.aet.hephaestus.reviews.project;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamReviewRequests;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedSnapshots.ElementRef;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal.HostTeamScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;

/**
 * An editor host asks for the review of a version that its team project submitted, and reads the team's reviews:
 * {@code /workspaces/{workspaceSlug}/host/teams/{teamProjectId}/reviews}. Both acts are the member's own, through the
 * same ports as the team's review page. Neither route holds a transaction: the review request pins its item outside
 * one.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host/teams/{teamProjectId}/reviews")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostReviewController {

    /** The newest observations that a host shows; the team's review page lists them all. */
    static final int OBSERVATIONS = 3;

    private final TeamReviewRequests requests;
    private final TeamReviewObservations observations;
    private final SubmittedSnapshots snapshots;
    private final TeamSubmissions submissions;

    @RateLimited(RateLimit.REVIEW_REQUEST)
    @PostMapping
    @Operation(
            operationId = "requestHostReview",
            summary = "Ask for the review of your team project's version",
            description = "Asks for the review of a version that the team project submitted, under the review setup"
                    + " that staff offered the team now. Each version has one review for each setup and set of"
                    + " practice versions: a repeat, or another member's request, returns that review. A refusal"
                    + " answers as it does on the team's review page.")
    @ApiResponse(responseCode = "200", description = "The review of the version")
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such team project for this session (unknown-team), or no version of it that the member"
                    + " can ask a review for, or no review setup for the team",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The team or the version changed while the request ran, so no review was started",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The version was withdrawn or has expired, or the workspace reviews no such work now. The"
                    + " problem type (review-refused or work-unreadable) and the label code name the cause, such as"
                    + " review.refused.version-ended or review.refused.team-ai-not-permitted. Accept codes that the"
                    + " client does not know",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "The member's review requests or the workspace's AI budget are used up. Retry-After, where"
                    + " present, says when to ask again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus could not read the version (work-unreadable). Another attempt can pass, and"
                    + " no time is known",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostReviewStartedDTO request(
            WorkspaceContext workspaceContext,
            @AuthenticationPrincipal HostSessionPrincipal session,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody HostReviewRequestDTO body) {
        return new HostReviewStartedDTO(requests.request(
                workspaceContext.id(),
                admitted(workspaceContext, session).teamId(),
                session.accountId(),
                body.versionId(),
                null));
    }

    @RateLimited(RateLimit.HOST_REVIEW_READ)
    @GetMapping("/{reviewId}")
    @Operation(
            operationId = "getHostReview",
            summary = "Read a review of your team project",
            description = "The review and its newest observations, under the same guard as the team's review page.")
    @ApiResponse(responseCode = "200", description = "The review and its newest observations")
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such team project for this session (unknown-team), or no review of it that the member"
                    + " can read",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its teams and reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostReviewDTO review(
            WorkspaceContext workspaceContext,
            @AuthenticationPrincipal HostSessionPrincipal session,
            @PathVariable UUID teamProjectId,
            @PathVariable UUID reviewId) {
        long workspace = workspaceContext.id();
        var team = admitted(workspaceContext, session);
        return observations
                .read(workspace, reviewId, session.accountId(), null, OBSERVATIONS)
                // A review of the member's other team reads as unknown here, as one that the member may not read.
                .filter(page -> page.teamId().equals(team.teamId()))
                .map(page -> HostReviewDTO.from(page, labels(workspace, page)))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "There is no review of this team project that you can read."));
    }

    /**
     * The team of this path, once the member may act for it now by the check of the team's read and a submission;
     * otherwise the answer of an unknown team, so a team whose mentor is off reads like one that does not exist.
     */
    private HostTeamScope admitted(WorkspaceContext workspace, HostSessionPrincipal session) {
        var team = Objects.requireNonNull(session.team(), "the host chain resolves the team of this path");
        if (!submissions.admits(new Sender(workspace.id(), team.teamId(), session.accountId())))
            throw new TeamSubmissionRefusedException(TeamSubmissionRefusedException.Reason.UNAVAILABLE);
        return team;
    }

    /** Read after the guarded page, so only the labels of a review that the member may read are read. */
    private Map<ElementRef, String> labels(long workspaceId, TeamReviewObservations.Page page) {
        return snapshots.labels(
                workspaceId,
                page.observations().stream()
                        .flatMap(observation -> observation.anchors().stream())
                        .filter(anchor -> anchor.snapshotId() != null)
                        .map(anchor -> new ElementRef(Objects.requireNonNull(anchor.snapshotId()), anchor.elementId()))
                        .distinct()
                        .toList());
    }
}
