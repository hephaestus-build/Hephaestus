package de.tum.cit.aet.hephaestus.reviews.practices.mcp;

import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.core.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.practices.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSummaryController;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_review}: where one review stands, as {@code ReviewSummaryController.get} reads it. */
@Component
@McpToolFor(controller = ReviewSummaryController.class, method = "get")
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["reviewId"], "additionalProperties": false,
             "properties": {"reviewId": {"type": "string", "format": "uuid"}}}
            """;

    private static final String OUTPUT_SCHEMA =
            """
            {"type": "object", "required": ["id", "contentState", "kind", "origin", "status", "createdAt", "completedAt", "stopReason", "item", "practices", "jobCount", "activeJobCount"],
             "additionalProperties": false,
             "properties": {"id": {"type": "string"}, "contentState": {"type": "string", "enum": ["SHOWN", "HIDDEN", "UNAVAILABLE"], "description": "HIDDEN: a team review whose team the caller may not read. UNAVAILABLE: the submitted version it read is no longer available. Both list no practices."},
                 "kind": {"type": "string"}, "origin": {"type": "string"}, "status": {"type": "string"},
                 "createdAt": {"type": "string"}, "completedAt": {"type": ["string", "null"]}, "stopReason": {"type": ["string", "null"]},
                 "item": %s, "practices": {"type": "array", "items": %s}, "jobCount": {"type": "integer"}, "activeJobCount": {"type": "integer"}}}
            """.formatted(McpProjections.ITEM_REFERENCE_SCHEMA, ReviewStatusProjection.SCHEMA);

    private final ReviewSummaryQueryService reviews;
    private final McpSchema.Tool definition;

    GetReviewTool(ReviewSummaryQueryService reviews, JsonMapper jsonMapper) {
        this.reviews = reviews;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review",
                "Get a review",
                "Returns where one practice review stands: its status, its stop reason, and for each practice its"
                        + " status and reason code, such as a practice readiness reason. It never returns outcomes or feedback.",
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
        UUID reviewId;
        try {
            reviewId = UUID.fromString(McpTools.requiredString(arguments, "reviewId"));
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument reviewId is not a review id.", malformed);
        }
        // A trial reads only for the admin who started it; to anyone else it reads as an unknown review (ADR 0118).
        ReviewDetailDTO review = reviews.detailForRequester(
                WorkspaceContextHolder.getContext().id(),
                reviewId,
                SecurityUtils.getCurrentAccountId()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)));
        return McpTools.result(new Result(
                review.id().toString(),
                review.contentState().name(),
                review.kind().name(),
                review.origin().name(),
                review.status().name(),
                review.createdAt().toString(),
                McpProjections.time(review.completedAt()),
                review.stopReason() == null ? null : review.stopReason().name(),
                McpProjections.ItemReference.of(review.item()),
                ReviewStatusProjection.all(review.practices()),
                review.jobCount(),
                review.activeJobCount()));
    }

    record Result(
            String id,
            String contentState,
            String kind,
            String origin,
            String status,
            String createdAt,
            @Nullable String completedAt,
            @Nullable String stopReason,
            McpProjections.ItemReference item,
            List<ReviewStatusProjection> practices,
            int jobCount,
            int activeJobCount) {}
}
