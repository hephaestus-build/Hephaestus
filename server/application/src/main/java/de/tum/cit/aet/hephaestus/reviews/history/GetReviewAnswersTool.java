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
@McpToolFor(controller = ReviewAnswersController.class, method = "answers", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewAnswersTool implements McpTool {
    private final ReviewAnswersService answers;
    private final JsonMapper mapper;
    private final McpSchema.Tool definition;

    GetReviewAnswersTool(ReviewAnswersService answers, JsonMapper mapper) {
        this.answers = answers;
        this.mapper = mapper;
        this.definition = McpTools.readTool(
                mapper,
                "get_review_answers",
                "Get review answers",
                "Returns each question of a review with its answers and evidence, the work without an answer and why,"
                        + " the findings, and what people said against them. Both lists are empty when the workflow asks"
                        + " no questions: then use list_reviews with reviewId and get_review_check."
                        + McpTools.DETAIL_PAGING
                        + McpTools.OUTSIDE_TEXT,
                """
                {"type":"object","additionalProperties":false,"required":["reviewId"],
                  "properties":{"reviewId":{"type":"string","format":"uuid"},"cursor":{"type":"string","minLength":66,"maxLength":75}}}
                """,
                """
                {"type":"object","description":"criteria and findings, as the page of the review shows them. Large answers return json and optional nextCursor."}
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
        var said = answers.read(WorkspaceContextHolder.getContext().id(), account, review);
        return McpTools.detail(mapper, McpTools.fields(mapper, said), arguments);
    }
}
