package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto.ReviewComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The observations and comparison of a team project's review, for its current members. A review that the reader may
 * not read, of another workspace or unknown, answers 404.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/reviews/{reviewId}")
@Tag(name = "Team reviews")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Validated
public class TeamReviewOutputController {
    private final TeamReviewOutputService reviews;

    @GetMapping("/results")
    @Operation(
            operationId = "listTeamReviewResults",
            summary = "List the observations of a review of your team project",
            description = "Newest first.")
    @ApiResponse(responseCode = "200", description = "A page of the review's observations")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "410",
            description = "Evidence no longer available: the work that the review read ended or is withheld",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public CursorPageDTO<ReviewResultDTO> listTeamReviewResults(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "25") @Min(1) @Max(TeamReviewObservations.MAX_PAGE_SIZE) int size) {
        return reviews.results(workspace.id(), reviewId, reader(), cursor, size);
    }

    @GetMapping("/compare")
    @Operation(
            operationId = "compareTeamReview",
            summary = "Compare a review of your team project with its baseline",
            description = "The server selects the baseline. FIRST_REVIEW means a closed review of an available"
                    + " submitted version has no earlier closed review of the same item, setup and team."
                    + " NOT_COMPARABLE means the comparison is unavailable.")
    @ApiResponse(responseCode = "200", description = "The comparison state and any problem changes")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ReviewComparisonDTO compareTeamReview(WorkspaceContext workspace, @PathVariable UUID reviewId) {
        return reviews.compare(workspace.id(), reviewId, reader());
    }

    private static long reader() {
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }
}
