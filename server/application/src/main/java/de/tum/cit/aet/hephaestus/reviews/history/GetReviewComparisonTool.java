package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = ReviewAnswersController.class, method = "comparison", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewComparisonTool implements McpTool {
    private final ReviewComparisons comparisons;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewComparisonTool(ReviewComparisons comparisons, JsonMapper mapper) {
        this.comparisons = comparisons;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_comparison",
                "Compare review answers",
                """
                Compares each workflow with its previous review of the same work. Returns up to 50 changed, new or
                missing answers per question, the counts of each and the findings. An absent answer does not mean
                that the work failed a check.""" + McpTools.DETAIL_PAGING + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["reviewId"],
                  "properties":{"reviewId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"Workflows with their previous review, questions and findings. Large comparisons return json and optional nextCursor."}
                """);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var review = McpTools.requiredId(arguments, "reviewId");
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        var comparison = comparisons.read(WorkspaceContextHolder.getContext().id(), account, review);
        return McpTools.detail(mapper, McpTools.fields(mapper, comparison), arguments);
    }
}
