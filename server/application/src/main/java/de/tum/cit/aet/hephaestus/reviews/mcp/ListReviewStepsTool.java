package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewStepsService;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewTraceController;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** {@code list_review_steps}: the steps of one review, as {@code ReviewTraceController.listSteps} reads them. */
@Component
@McpToolFor(controller = ReviewTraceController.class, method = "listSteps", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListReviewStepsTool implements McpTool {
    /** A path has up to 512 characters, and a full page fits the size budget with such paths and long practice names. */
    static final int PAGE_SIZE = 8;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["reviewId"], "additionalProperties": false,
             "properties": {"reviewId": {"type": "string", "format": "uuid"},
                            "page": {"type": "integer", "minimum": 0, "description": "Zero-based page of %d steps"}}}
            """.formatted(PAGE_SIZE);

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["contentState", "steps", "page", "hasMore"], "additionalProperties": false,
             "properties": {"contentState": {"type": "string", "enum": ["SHOWN", "HIDDEN", "UNAVAILABLE"], "description": "HIDDEN: a team review whose team the caller may not read, or a personal review, whose steps stay private. UNAVAILABLE: the submitted version it read is no longer available. Both list no steps."},
                 "page": {"type": "integer"}, "hasMore": {"type": "boolean"}, "steps": {"type": "array", "items": {"type": "object", "description": "One step with the fields of the page. path is its place in the workflow, and label says what it does. reason says why it failed, and is null unless state is FAILED. contents says whether get_review_step can give what the step gave back"}}}}
            """;

    private final ReviewStepsService steps;
    private final JsonMapper jsonMapper;
    private final McpSchema.Tool definition;

    ListReviewStepsTool(ReviewStepsService steps, JsonMapper jsonMapper) {
        this.steps = steps;
        this.jsonMapper = jsonMapper;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_review_steps",
                "List the steps of a review",
                "Lists what the program of one review did, in the order in which the steps began: each step"
                        + " with its state and reason. If contentState is SHOWN and the first page is empty, the"
                        + " review has no stored steps. A step is what the program says about itself, so it does not prove"
                        + " that a source was read. get_review_step gives what one step gave back."
                        + McpTools.OUTSIDE_TEXT,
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
        var found = steps.ofReview(
                WorkspaceContextHolder.getContext().id(),
                ReviewIds.of(arguments, "reviewId"),
                SecurityUtils.getCurrentAccountId()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)));
        return McpTools.pageResult(jsonMapper, page(found, McpTools.optionalInt(arguments, "page", 0)));
    }

    static Result page(ReviewStepsDTO found, int page) {
        long from = (long) page * PAGE_SIZE;
        return new Result(
                found.contentState(),
                found.steps().stream().skip(from).limit(PAGE_SIZE).toList(),
                page,
                found.steps().size() > from + PAGE_SIZE);
    }

    record Result(ReviewContentState contentState, List<ReviewStepDTO> steps, int page, boolean hasMore) {}
}
