package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewQueueService;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(
        controller = ReviewOverviewController.class,
        method = "getPracticeReviewQueue",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewQueueTool implements McpTool {

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["asOf", "running", "waiting", "oldestWaitingSince", "head", "finishedLastHour", "finishedLastDay", "finishedPerHourLastDay"],
             "properties": {
               "asOf": {"type": "string", "format": "date-time"},
               "running": {"type": "integer"},
               "waiting": {"type": "integer"},
               "oldestWaitingSince": {"type": ["string", "null"], "format": "date-time", "description": "When the oldest wait began, among the reviews you may read. Null if none of them waits. A waiting board review counts in waiting, but not here."},
               "finishedLastHour": {"type": "integer"},
               "finishedLastDay": {"type": "integer", "description": "Reviews finished in the last 24 hours."},
               "finishedPerHourLastDay": {"type": "number", "description": "Average reviews finished per hour over the last 24 hours."},
               "head": {"type": "array", "maxItems": %1$s, "description": "Up to %1$s jobs at the head of the queue, among the reviews you may read. A job of a board review counts in running and waiting, but is not here.",
                 "items": {"type": "object", "description": "One job with the fields of the page: its review, status, work, progress and since, when it became available to run."}}}}
            """.formatted(ReviewQueueService.HEAD_SIZE);

    private final ReviewQueueService queue;
    private final JsonMapper jsonMapper;
    private final McpSchema.Tool definition;

    GetReviewQueueTool(ReviewQueueService queue, JsonMapper jsonMapper) {
        this.queue = queue;
        this.jsonMapper = jsonMapper;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_queue",
                "Get review queue",
                "Shows the current review queue and recent completion rate to check if anything is stuck."
                        + " It gives counts of running and waiting reviews, the oldest wait and the queue head."
                        + " The counts cover every review. The oldest wait and the queue head cover only the reviews you may read."
                        + " These counts and times measure how Hephaestus runs reviews."
                        + " Use list_reviews to see more reviews and get_review for one review from the queue head."
                        + McpTools.OUTSIDE_TEXT,
                McpTools.NO_INPUT,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.pageResult(
                jsonMapper,
                queue.queue(
                        WorkspaceContextHolder.getContext().id(),
                        SecurityUtils.getCurrentAccountId()
                                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED))));
    }
}
