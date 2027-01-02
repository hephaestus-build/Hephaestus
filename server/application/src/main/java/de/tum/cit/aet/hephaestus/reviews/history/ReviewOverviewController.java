package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRangeFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOverviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewQueueService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewTimingService;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewOverviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewTimingDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The workspace's practice reviews in aggregate: counts over time, how long each stage took, and the queue now. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/reviews")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@Validated
@RequireAtLeastWorkspaceAdmin
public class ReviewOverviewController {

    static final String ALL_TIME_DESCRIPTION = "True counts all of the workspace's practice reviews: from the UTC"
            + " day of the first one's request, whatever from says, so the range may span more than 400 days. The"
            + " response's from says where it started.";

    private static final String WHOLE_DAYS = " The range is widened to whole UTC days: from rounds down and to rounds"
            + " up to a UTC midnight, and the response's from and to give the range counted.";

    private final ReviewOverviewService overviewService;
    private final ReviewTimingService timingService;
    private final ReviewQueueService queueService;
    private final ReviewHealthService healthService;
    private final Clock clock;

    @GetMapping("/overview")
    @Operation(
            summary = "Count practice reviews, checks and feedback in a time range",
            description = "In total, over time and by practice. Reviews count by when they were created, a board"
                    + " review by the UTC day of it, checks by when they were recorded"
                    + " and feedback by when it was created. The range is split into UTC days, weeks or months, by"
                    + " its length. A count read from 1 to 4 reviews is null, as is a total that could reveal it."
                    + " Queued and running counts are exact. Results and the counts by practice leave out personal"
                    + " reviews." + WHOLE_DAYS,
            operationId = "getReviewOverview")
    @ApiResponse(responseCode = "200", description = "Practice reviews counted")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid range",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ReviewOverviewDTO> getPracticeReviewOverview(
            WorkspaceContext workspaceContext,
            @ParameterObject TimeRangeFilterParams range,
            @Parameter(description = ALL_TIME_DESCRIPTION) @RequestParam(defaultValue = "false") boolean allTime) {
        TimeRange counted = allTime ? overviewService.allTime(workspaceContext.id(), range.to()) : range.toRange(clock);
        return ResponseEntity.ok(overviewService.overview(workspaceContext.id(), counted));
    }

    @GetMapping("/timing")
    @Operation(
            summary = "Measure how long each stage of the practice reviews in a time range took",
            description = "The median and 90th percentile of each stage, over the reviews created in the range,"
                    + " and the reviews that need a look. A board review is left out, as"
                    + " its stage times are exact. A stage measured on 1 to 4 reviews is null. Queue waits and"
                    + " budget holds are counted as they stand now, whenever the review was requested." + WHOLE_DAYS,
            operationId = "getReviewTiming")
    @ApiResponse(responseCode = "200", description = "Practice reviews measured")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid range",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ReviewTimingDTO> getPracticeReviewTiming(
            WorkspaceContext workspaceContext,
            @ParameterObject TimeRangeFilterParams range,
            @Parameter(description = ALL_TIME_DESCRIPTION) @RequestParam(defaultValue = "false") boolean allTime) {
        TimeRange measured =
                allTime ? overviewService.allTime(workspaceContext.id(), range.to()) : range.toRange(clock);
        return ResponseEntity.ok(timingService.timing(workspaceContext.id(), measured));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/queue")
    @Operation(
            summary = "Show the practice review queue as it stands now",
            description = "How many practice reviews run and wait now, the oldest wait, the"
                    + " reviews at the head of the queue, and how many reviews finished in the last hour and the last"
                    + " 24 hours.",
            operationId = "getReviewQueue")
    @ApiResponse(responseCode = "200", description = "Practice review queue returned")
    public ResponseEntity<ReviewQueueDTO> getPracticeReviewQueue(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(queueService.queue(
                workspaceContext.id(), SecurityUtils.getCurrentAccountId().orElseThrow()));
    }

    @GetMapping("/health")
    @Operation(summary = "Show current practice review health problems", operationId = "getReviewHealth")
    @ApiResponse(responseCode = "200", description = "Practice review health problems returned")
    public ResponseEntity<ReviewHealthDTO> getPracticeReviewHealth(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(new ReviewHealthDTO(healthService.health(
                workspaceContext, SecurityUtils.getCurrentAccountId().orElseThrow())));
    }
}
