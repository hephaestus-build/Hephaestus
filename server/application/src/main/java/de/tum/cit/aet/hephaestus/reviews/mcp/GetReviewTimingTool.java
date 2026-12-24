package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTimingService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimeSharesDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingStageDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(
        controller = ReviewOverviewController.class,
        method = "getPracticeReviewTiming",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewTimingTool implements McpTool {

    private static final int DEFAULT_DAYS = 7;

    private static final String INPUT_SCHEMA = """
        {"type": "object", "additionalProperties": false,
         "properties": {"days": {"type": "integer", "enum": [7, 30, 90], "default": %s,
           "description": "How many UTC days to measure, today included."}}}
        """.formatted(DEFAULT_DAYS);

    private static final String STAGE_SCHEMA = """
        {"type": "object", "additionalProperties": false, "required": ["medianSeconds", "p90Seconds"],
         "properties": {
           "medianSeconds": {"type": ["number", "null"], "description": "Median duration in seconds. Null with no measurements, or with measurements of 1 to 4 reviews."},
           "p90Seconds": {"type": ["number", "null"], "description": "90th percentile duration in seconds. Null with no measurements, or with measurements of 1 to 4 reviews."}}}
        """;

    private static final String SHARES_SCHEMA = """
        {"type": ["object", "null"], "additionalProperties": false,
         "description": "Each stage's share of measured time, from 0 to 1. Null when the shares are unavailable.",
         "required": ["asked", "queue", "preparation", "model", "runUnsplit", "posted"],
         "properties": {
           "asked": {"type": "number"}, "queue": {"type": "number"}, "preparation": {"type": "number"},
           "model": {"type": "number"}, "runUnsplit": {"type": "number", "description": "Run time without separate preparation and model times."},
           "posted": {"type": ["number", "null"]}}}
        """;

    private static final String OUTPUT_SCHEMA = """
        {"type": "object", "additionalProperties": false,
         "required": ["from", "to", "asked", "queue", "preparation", "model", "posted", "total", "totalShares", "finished", "finishedShares", "waitingLong", "finishedAfterMerge"],
         "properties": {
           "from": {"type": "string", "format": "date-time"},
           "to": {"type": "string", "format": "date-time"},
           "asked": %1$s,
           "queue": %1$s,
           "preparation": %1$s,
           "model": %1$s,
           "posted": %1$s,
           "total": %1$s,
           "totalShares": %2$s,
           "finished": %1$s,
           "finishedShares": %2$s,
           "waitingLong": {"type": "integer", "description": "Reviews still waiting after more than 10 minutes."},
           "finishedAfterMerge": {"type": ["integer", "null"], "description": "Reviews that finished after the work was merged. Null if the total, the reviews started by the merge, or the other reviews is 1 to 4."}}}
        """.formatted(STAGE_SCHEMA, SHARES_SCHEMA);

    private final ReviewTimingService timing;
    private final Clock clock;
    private final McpSchema.Tool definition;

    GetReviewTimingTool(ReviewTimingService timing, Clock clock, JsonMapper jsonMapper) {
        this.timing = timing;
        this.clock = clock;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_timing",
                "Get review timing",
                "Shows how long reviews wait and how much time each stage takes over the last 7, 30 or 90 UTC days."
                        + " It gives the median, 90th percentile, stage shares, and counts of long waits and finishes after merge."
                        + " The times leave out team reviews that you may not read."
                        + " These times and counts measure how Hephaestus runs reviews."
                        + " Use list_reviews to find reviews in a time range and get_review for one review.",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        int days = McpTools.optionalInt(arguments, "days", DEFAULT_DAYS);
        Instant to = clock.instant();
        // The service counts whole UTC days, so the window starts at one: today and the days before it.
        var range = new TimeRange(to.truncatedTo(ChronoUnit.DAYS).minus(days - 1, ChronoUnit.DAYS), to);
        return McpTools.result(
                Result.of(timing.timing(WorkspaceContextHolder.getContext().id(), range)));
    }

    // Leaves out the READ stage: when a person first read their feedback is not an operational fact
    // of ADR 0172 decision 1, and in a small team its median is one person's reading time.
    record Result(
            Instant from,
            Instant to,
            Stage asked,
            Stage queue,
            Stage preparation,
            Stage model,
            Stage posted,
            Stage total,
            @Nullable Shares totalShares,
            Stage finished,
            @Nullable Shares finishedShares,
            long waitingLong,
            @Nullable Long finishedAfterMerge) {
        static Result of(ReviewTimingDTO timing) {
            return new Result(
                    timing.from(),
                    timing.to(),
                    Stage.of(timing.asked()),
                    Stage.of(timing.queue()),
                    Stage.of(timing.preparation()),
                    Stage.of(timing.model()),
                    Stage.of(timing.posted()),
                    Stage.of(timing.total()),
                    Shares.of(timing.totalShares()),
                    Stage.of(timing.finished()),
                    Shares.of(timing.finishedShares()),
                    timing.waitingLong(),
                    timing.finishedAfterMerge());
        }
    }

    record Stage(@Nullable Double medianSeconds, @Nullable Double p90Seconds) {
        static Stage of(ReviewTimingStageDTO stage) {
            return new Stage(stage.medianSeconds(), stage.p90Seconds());
        }
    }

    record Shares(
            double asked,
            double queue,
            double preparation,
            double model,
            double runUnsplit,
            @Nullable Double posted) {
        static @Nullable Shares of(@Nullable ReviewTimeSharesDTO shares) {
            return shares == null
                    ? null
                    : new Shares(
                            shares.asked(),
                            shares.queue(),
                            shares.preparation(),
                            shares.model(),
                            shares.runUnsplit(),
                            shares.posted());
        }
    }
}
