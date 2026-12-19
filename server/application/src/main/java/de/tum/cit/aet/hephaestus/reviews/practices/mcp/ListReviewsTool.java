package de.tum.cit.aet.hephaestus.reviews.practices.mcp;

import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.core.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.practices.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSummaryController;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewQueueState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code list_reviews}: the newest reviews and where each stands, as {@code ReviewSummaryController.listReviews}
 * reads them. No title, no outcome and no feedback count goes out (ADR 0110 § Data contract). A review counts its
 * practices by status; {@code get_review} lists each practice, so a page stays small enough for a client's tool
 * output (ADR 0110, Update 2026-11-30).
 */
@Component
@McpToolFor(controller = ReviewSummaryController.class, method = "listReviews")
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListReviewsTool implements McpTool {

    private static final int PAGE_SIZE = 25;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "properties": {
               "page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 25 reviews"},
               "status": {"type": "array", "items": {"type": "string", "enum": ["QUEUED", "RUNNING", "COMPLETE", "PARTIAL", "FAILED", "CANCELLED"]},
                          "description": "Only reviews in one of these statuses"},
               "queueState": {"type": "string", "enum": ["WAITING", "HELD", "RUNNING"],
                              "description": "Only reviews whose job waits for a server, is held for budget, or runs now, as the queue counts them"},
               "itemId": {"type": "string", "pattern": "^[1-9][0-9]*$", "description": "Only the reviews of one item: the item.id of an earlier result"},
               "practiceSlug": {"type": "string", "description": "Only reviews with a result of this practice. A trial, and a review that ended without a result, has none: filter by itemId to list them"},
               "groupSlug": {"type": "string", "description": "Only reviews with a result of a practice of this group. A trial, and a review that ended without a result, has none: filter by itemId to list them"},
               "kind": {"type": "string", "enum": ["ITEM", "SCAN"]},
               "from": {"type": "string", "format": "date-time", "description": "Only reviews created at or after this time"},
               "to": {"type": "string", "format": "date-time", "description": "Only reviews created before this time"},
               "sort": {"type": "string", "enum": ["NEWEST", "OLDEST"], "description": "By creation time; NEWEST by default"}}}
            """;

    static final String REVIEW_SCHEMA = """
            {"type": "object", "required": ["id", "contentState", "kind", "origin", "status", "createdAt", "completedAt", "stopReason", "item", "practiceCounts"],
             "additionalProperties": false,
             "properties": {"id": {"type": "string"}, "contentState": {"type": "string", "enum": ["SHOWN", "HIDDEN", "UNAVAILABLE"], "description": "HIDDEN: a team review whose team the caller may not read. UNAVAILABLE: the submitted version it read is no longer available. Both count no practices."},
                 "kind": {"type": "string"}, "origin": {"type": "string"}, "status": {"type": "string"},
                 "createdAt": {"type": "string"}, "completedAt": {"type": ["string", "null"]}, "stopReason": {"type": ["string", "null"]},
                 "item": %s,
                 "practiceCounts": {"type": "object", "additionalProperties": {"type": "integer", "minimum": 1},
                                    "description": "How many practices of the review have each status. get_review lists each practice with its reason code"}}}
            """.formatted(McpProjections.ITEM_REFERENCE_SCHEMA);

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["reviews", "page", "hasMore"], "additionalProperties": false,
             "properties": {"page": {"type": "integer"}, "hasMore": {"type": "boolean"}, "reviews": {"type": "array", "items": %s}}}
            """.formatted(REVIEW_SCHEMA);

    private final ReviewSummaryQueryService reviews;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    ListReviewsTool(ReviewSummaryQueryService reviews, JsonMapper jsonMapper, Validator validator) {
        this.reviews = reviews;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_reviews",
                "List reviews",
                "Lists practice reviews of this workspace, newest first, 25 to a page, with their status, stop reason"
                        + " and how many practices have each status. Filter by status, queue state, item, practice,"
                        + " group or time to find the reviews you need instead of paging through all of them: for"
                        + " example status FAILED for failures, or queueState WAITING for what waits now. Then call"
                        + " get_review for each practice's status and reason code. It names work by repository and"
                        + " number only.",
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
        Arguments input = McpTools.input(jsonMapper, validator, arguments, Arguments.class);
        int page = input.page() == null ? 0 : input.page();
        var filter = new ReviewFilterParams(
                input.status() == null || input.status().isEmpty() ? null : input.status(),
                input.kind(),
                null,
                input.itemId(),
                input.practiceSlug(),
                input.groupSlug(),
                input.from(),
                input.to(),
                input.sort(),
                input.queueState());
        Sort.Direction direction = input.sort() == ReviewListSort.OLDEST ? Sort.Direction.ASC : Sort.Direction.DESC;
        // A trial is listed only for the admin who started it (ADR 0118).
        Page<ReviewSummaryDTO> found = reviews.list(
                WorkspaceContextHolder.getContext().id(),
                filter.validated(),
                null,
                SecurityUtils.getCurrentAccountId()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)),
                PageRequest.of(page, PAGE_SIZE, Sort.by(direction, "createdAt", "id")));
        return McpTools.result(
                new Result(found.getContent().stream().map(ListReviewsTool::row).toList(), page, found.hasNext()));
    }

    /** The handler's filter, without the review id, which get_review reads. */
    record Arguments(
            @Nullable @Min(0) Integer page,
            @Nullable List<ReviewStatus> status,
            @Nullable ReviewQueueState queueState,
            @Nullable Long itemId,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable ReviewKind kind,
            @Nullable Instant from,
            @Nullable Instant to,
            @Nullable ReviewListSort sort) {}

    static Review row(ReviewSummaryDTO review) {
        return new Review(
                review.id().toString(),
                review.contentState().name(),
                review.kind().name(),
                review.origin().name(),
                review.status().name(),
                review.createdAt().toString(),
                McpProjections.time(review.completedAt()),
                review.stopReason() == null ? null : review.stopReason().name(),
                McpProjections.ItemReference.of(review.item()),
                counts(review.practices()));
    }

    /** The practices of one review by status, in the order of the status enum. */
    static Map<String, Integer> counts(List<ReviewPracticeDTO> practices) {
        var counts = new EnumMap<ReviewPracticeStatus, Integer>(ReviewPracticeStatus.class);
        for (var practice : practices) {
            counts.merge(practice.status(), 1, Integer::sum);
        }
        var named = new LinkedHashMap<String, Integer>();
        counts.forEach((status, count) -> named.put(status.name(), count));
        return named;
    }

    record Result(List<Review> reviews, int page, boolean hasMore) {}

    record Review(
            String id,
            String contentState,
            String kind,
            String origin,
            String status,
            String createdAt,
            @Nullable String completedAt,
            @Nullable String stopReason,
            McpProjections.ItemReference item,
            Map<String, Integer> practiceCounts) {}
}
