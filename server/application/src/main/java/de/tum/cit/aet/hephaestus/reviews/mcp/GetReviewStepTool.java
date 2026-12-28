package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewStepsService;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewTraceController;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code get_review_step}: one step, as {@code ReviewTraceController.getStep} reads it, without the contents
 * that can quote the work.
 */
@Component
@McpToolFor(controller = ReviewTraceController.class, method = "getStep", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewStepTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["reviewId", "stepId"], "additionalProperties": false,
             "properties": {"reviewId": {"type": "string", "format": "uuid"},
                            "stepId": {"type": "string", "format": "uuid", "description": "The id of a step from list_review_steps"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["step"], "additionalProperties": false, "properties": {"step": %s}}
            """.formatted(ReviewStepProjection.SCHEMA);

    private final ReviewStepsService steps;
    private final McpSchema.Tool definition;

    GetReviewStepTool(ReviewStepsService steps, JsonMapper jsonMapper) {
        this.steps = steps;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_step",
                "Get a step of a review",
                "Returns one step of a review's program with its state and its reason code. It never returns what the"
                        + " step gave back, because that can quote the work.",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireWorkspaceAdminMembership
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(result(steps.one(
                WorkspaceContextHolder.getContext().id(),
                ReviewStepProjection.id(arguments, "reviewId"),
                ReviewStepProjection.id(arguments, "stepId"),
                SecurityUtils.getCurrentAccountId()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)))));
    }

    static Result result(ReviewStepDetailDTO step) {
        return new Result(ReviewStepProjection.of(step.step()));
    }

    record Result(ReviewStepProjection step) {}
}
