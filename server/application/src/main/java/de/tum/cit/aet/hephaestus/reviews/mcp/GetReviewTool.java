package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailController;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDetailDTO;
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

/** {@code get_review}: where one review stands, as {@code ReviewDetailController.get} reads it. */
@Component
@McpToolFor(controller = ReviewDetailController.class, method = "get", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["reviewId"], "additionalProperties": false,
             "properties": {"reviewId": {"type": "string", "format": "uuid"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["id", "contentState", "kind", "origin", "status", "createdAt", "completedAt", "stopReason", "item", "practices", "linkedIssueNotes", "jobCount", "activeJobCount"],
             "additionalProperties": false,
             "properties": {"id": {"type": "string"}, "contentState": {"type": "string", "enum": ["SHOWN", "HIDDEN", "UNAVAILABLE"], "description": "HIDDEN: a team review whose team the caller may not read. UNAVAILABLE: the submitted version it read is no longer available. Both list no practices."},
                 "kind": {"type": "string"}, "origin": {"type": "string"}, "status": {"type": "string"},
                 "createdAt": {"type": "string"}, "completedAt": {"type": ["string", "null"]}, "stopReason": {"type": ["string", "null"]},
                 "linkedIssueNotes": {"type": "array", "items": {"type": "string"}}, "item": %s, "practices": {"type": "array", "items": %s}, "jobCount": {"type": "integer"}, "activeJobCount": {"type": "integer"}}}
            """.formatted(ItemReference.SCHEMA, ReviewStatusProjection.SCHEMA);

    private final ReviewDetailQueryService reviews;
    private final McpSchema.Tool definition;

    GetReviewTool(ReviewDetailQueryService reviews, JsonMapper jsonMapper) {
        this.reviews = reviews;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review",
                "Get a review",
                "Returns where one practice review stands: its status, its stop reason, and for each practice its"
                        + " status and reason code. Where the page shows coverage, it gives the number of items listed and"
                        + " finished. It never returns outcomes or feedback.",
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
        var live = review.live();
        return McpTools.result(new Result(
                review.id().toString(),
                review.contentState().name(),
                review.kind().name(),
                review.origin().name(),
                live.status().name(),
                review.createdAt().toString(),
                McpTool.time(review.completedAt()),
                review.stopReason() == null ? null : review.stopReason().name(),
                ItemReference.of(review.item()),
                live.practices().stream().map(ReviewStatusProjection::of).toList(),
                review.linkedIssueNotes(),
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
            ItemReference item,
            List<ReviewStatusProjection> practices,
            List<String> linkedIssueNotes,
            int jobCount,
            int activeJobCount) {}
}
