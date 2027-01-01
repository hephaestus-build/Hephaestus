package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewDetailController;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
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
         "properties": {"reviewId": {"type": "string", "format": "uuid"},"cursor":{"type":"string"}}}
        """;

    private static final String OUTPUT_SCHEMA = """
        {"type": "object",
         "description": "The review with the fields of its page. contentState HIDDEN: a board review, which lists no practices. practices lists each practice with its outcome counts, and live says where each one stands now"}
        """;

    private final ReviewDetailQueryService reviews;
    private final McpWriteAccess access;
    private final JsonMapper jsonMapper;
    private final McpSchema.Tool definition;

    GetReviewTool(ReviewDetailQueryService reviews, JsonMapper jsonMapper, McpWriteAccess access) {
        this.access = access;
        this.reviews = reviews;
        this.jsonMapper = jsonMapper;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review",
                "Get a review",
                "Returns one practice review with everything that its page shows: the work, who requested it, its"
                        + " status and stop reason, each practice with its reason and outcome counts, its feedback"
                        + " counts, model and cost. Test outcomes also require practices:write."
                        + McpTools.DETAIL_PAGING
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
        if (review.kind() == ReviewKind.TRIAL && !review.outcomes().isEmpty())
            access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
        return McpTools.detail(jsonMapper, McpTools.fields(jsonMapper, review), arguments);
    }
}
