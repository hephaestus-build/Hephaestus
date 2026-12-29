package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeBucketSize;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.time.TimeRangeFilterParams;
import de.tum.cit.aet.hephaestus.reviews.review.dto.PracticeActivityDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewOverviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingDTO;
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
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    @GetMapping("/by-practice")
    @Operation(
            operationId = "getPracticeActivity",
            summary = "Compare weekly results and checks by practice",
            description = "Live work only. Results count by recording time, runs and feedback by creation time."
                    + " Answers are the latest responses to that feedback." + WHOLE_DAYS)
    public PracticeActivityDTO getPracticeActivity(
            WorkspaceContext workspace,
            @ParameterObject TimeRangeFilterParams range,
            @Parameter(description = ALL_TIME_DESCRIPTION) @RequestParam(defaultValue = "false") boolean allTime) {
        var period = allTime ? overviewService.allTime(workspace.id(), null, range.to()) : range.toRange(clock);
        return overviewService.activity(workspace.id(), period);
    }

    @GetMapping("/overview")
    @Operation(
            summary = "Count practice reviews, results and feedback in a time range",
            description = "In total, over time and by practice. Reviews count by when they were created, a board"
                    + " review by the UTC day of it, results by when they were recorded"
                    + " and feedback by when it was created. By default the range is split into UTC days, weeks or months, by"
                    + " its length. Review and result counts are exact. Results exclude board reviews and Calibration."
                    + " Feedback counts include only readable pieces."
                    + WHOLE_DAYS,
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
            @Parameter(description = ALL_TIME_DESCRIPTION) @RequestParam(defaultValue = "false") boolean allTime,
            @Parameter(description = "Exclude Calibration tests from the review counts")
                    @RequestParam(defaultValue = "false")
                    boolean liveOnly,
            @Parameter(
                            description =
                                    "Override the interval. HOUR requires one UTC day. Board reviews stay at the start of their UTC day.")
                    @RequestParam(required = false)
                    @Nullable
                    TimeBucketSize bucket) {
        Long reader = liveOnly ? null : SecurityUtils.getCurrentAccountId().orElseThrow();
        TimeRange counted = (allTime
                        ? overviewService.allTime(workspaceContext.id(), reader, range.to())
                        : range.toRange(clock))
                .utcDays();
        if (bucket == TimeBucketSize.HOUR) {
            TimeRangeFilterParams.requireSingleDay(counted);
        }
        return ResponseEntity.ok(overviewService.overview(workspaceContext.id(), reader, counted, bucket));
    }

    @GetMapping("/timing")
    @Operation(
            summary = "Measure how long each stage of the practice reviews in a time range took",
            description = "The median and 90th percentile of each stage, over the reviews created in the range,"
                    + " and the reviews that need a look. A board review is left out, as"
                    + " its stage times are exact. Queue waits and"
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
        TimeRange measured = allTime
                ? overviewService.allTime(
                        workspaceContext.id(),
                        SecurityUtils.getCurrentAccountId().orElseThrow(),
                        range.to())
                : range.toRange(clock);
        return ResponseEntity.ok(timingService.timing(workspaceContext.id(), measured));
    }

    @GetMapping("/queue")
    @Operation(
            summary = "Show the practice review queue as it stands now",
            description =
                    "How many practice reviews run, wait and are held for budget now, the oldest wait, the"
                            + " reviews at the head of the queue, and how many jobs finished in the last hour and the last"
                            + " 24 hours. Set profile to true for live review counts, wait times and eligible jobs in dispatch order.",
            operationId = "getReviewQueue")
    @ApiResponse(responseCode = "200", description = "Practice review queue returned")
    public ResponseEntity<ReviewQueueDTO> getPracticeReviewQueue(
            WorkspaceContext workspaceContext, @RequestParam(defaultValue = "false") boolean profile) {
        return ResponseEntity.ok(queueService.queue(
                workspaceContext.id(), SecurityUtils.getCurrentAccountId().orElseThrow(), profile));
    }

    @GetMapping("/health")
    @Operation(summary = "Show current practice review health problems", operationId = "getReviewHealth")
    @ApiResponse(responseCode = "200", description = "Practice review health problems returned")
    public ResponseEntity<ReviewHealthDTO> getPracticeReviewHealth(WorkspaceContext workspaceContext) {
        return ResponseEntity.ok(new ReviewHealthDTO(healthService.health(
                workspaceContext, SecurityUtils.getCurrentAccountId().orElseThrow())));
    }
}
