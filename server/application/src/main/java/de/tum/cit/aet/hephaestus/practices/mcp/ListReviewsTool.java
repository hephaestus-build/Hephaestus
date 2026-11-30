package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.core.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.review.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.practices.review.ReviewSummaryController;
import de.tum.cit.aet.hephaestus.practices.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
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
             "properties": {"page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 25 reviews, newest first"}}}
            """;

    static final String REVIEW_SCHEMA = """
            {"type": "object", "required": ["id", "contentState", "kind", "origin", "status", "createdAt", "completedAt", "stopReason", "item", "practiceCounts"],
             "additionalProperties": false,
             "properties": {"id": {"type": "string"}, "contentState": {"type": "string", "enum": ["SHOWN", "HIDDEN", "UNAVAILABLE"], "description": "HIDDEN: a team review, whose practices only its team reads. UNAVAILABLE: the submitted version it read is no longer available. Both count no practices."},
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
    private final McpSchema.Tool definition;

    ListReviewsTool(ReviewSummaryQueryService reviews, JsonMapper jsonMapper) {
        this.reviews = reviews;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_reviews",
                "List reviews",
                "Lists the newest practice reviews of this workspace with their status, stop reason and how many"
                        + " practices have each status. get_review lists each practice of one review with its reason"
                        + " code. It names work by repository and number only.",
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
        int page = Math.max(0, McpTools.optionalInt(arguments, "page", 0));
        var filter = new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null);
        Page<ReviewSummaryDTO> found = reviews.list(
                WorkspaceContextHolder.getContext().id(),
                filter.validated(),
                PageRequest.of(page, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return McpTools.result(
                new Result(found.getContent().stream().map(ListReviewsTool::row).toList(), page, found.hasNext()));
    }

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
