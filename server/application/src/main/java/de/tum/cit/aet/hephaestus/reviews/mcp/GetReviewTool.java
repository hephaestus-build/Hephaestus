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
import java.util.Map;
import java.util.UUID;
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
            {"type": "object",
             "description": "The review with the fields of its page. contentState HIDDEN: a board review, which lists no practices. practices lists each practice with its outcome counts, and live says where each one stands now"}
            """;

    private final ReviewDetailQueryService reviews;
    private final ReviewCallAccess access;
    private final JsonMapper jsonMapper;
    private final McpSchema.Tool definition;

    GetReviewTool(ReviewDetailQueryService reviews, ReviewCallAccess access, JsonMapper jsonMapper) {
        this.reviews = reviews;
        this.access = access;
        this.jsonMapper = jsonMapper;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review",
                "Get a review",
                "Returns one practice review with everything that its page shows: the work, who requested it, its"
                        + " status and stop reason, each practice with its reason, outcome counts and visible failed steps, its feedback"
                        + " counts, model and cost."
                        + McpTools.OUTSIDE_TEXT,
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
        UUID reviewId = McpTools.requiredId(arguments, "reviewId");
        // A trial reads as an unknown review to an admin who may not read the repository of its work.
        var workspace = WorkspaceContextHolder.getContext();
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        ReviewDetailDTO review = reviews.detailForRequester(workspace.id(), reviewId, account);
        if (review.practices().stream().noneMatch(practice -> practice.failures() != null)
                || access.permits(workspace, reviewId, account)) return McpTools.pageResult(jsonMapper, review);

        var fields = McpTools.fields(jsonMapper, review);
        fields.put(
                "practices",
                review.practices().stream()
                        .map(practice -> {
                            var row = McpTools.fields(jsonMapper, practice);
                            row.remove("failures");
                            return row;
                        })
                        .toList());
        return McpTools.result(fields);
    }
}
