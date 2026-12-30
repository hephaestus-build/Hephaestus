package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(
        controller = ReviewOverviewController.class,
        method = "getPracticeReviewHealth",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewHealthTool implements McpTool {
    private static final String OUTPUT_SCHEMA = """
        {"type": "object", "additionalProperties": false, "required": ["problems"],
         "properties": {
           "problems": {"type": "array", "maxItems": 10,
             "items": {"type": "object", "additionalProperties": false,
               "required": ["code", "severity", "evidence", "drillDown"],
               "properties": {
                 "code": {"type": "string", "enum": ["RUN_STALLED", "QUEUE_STALLED", "QUEUE_HELD_FOR_BUDGET", "REVIEWS_OFF", "AUTOMATIC_REVIEWS_OFF", "NO_MODEL", "UNOFFERED_CAPABILITIES", "UNCAPTURABLE_READS", "DELIVERY_PAUSED", "FEEDBACK_OFF", "NOTHING_IN_SCOPE"],
                   "description": "REVIEWS_OFF: no review of the practices can start. Practice reviews are off, or the switch that a practice needs is off: a practice without a review event starts only when requested reviews are on. AUTOMATIC_REVIEWS_OFF: work activity does not start the practices, but requested, scheduled and backfill reviews do. NO_MODEL: no review model is ready. An admin changes these three in the web app: the first two on Review settings, the model on AI models. UNOFFERED_CAPABILITIES: the item kind does not offer an event or the About role that the practice names. UNCAPTURABLE_READS: Hephaestus cannot read a source that the practice declares for its item kind. These two stop reviews of an item of that kind. A scan of repository files can still use the practice. For these two, change the definition of each practice named in the evidence."},
                 "severity": {"type": "string", "enum": ["CRITICAL", "WARNING"]},
                 "drillDown": {"type": "string", "enum": ["get_review_queue", "get_review_settings", "get_feedback_settings", "list_practices"]},
                 "evidence": {"oneOf": [
                   {"type": "object", "additionalProperties": false,"required":["stalledRuns"],"properties":{"stalledRuns":{"type":"integer"}}},
                   {"type": "object", "additionalProperties": false,
                    "required": ["waiting", "oldestWaitSeconds", "finishedLastHour", "queueP90Seconds", "dispatch"],
                    "properties": {
                      "waiting": {"type": "integer"},
                      "oldestWaitSeconds": {"type": ["number", "null"], "description": "How long the oldest waiting review has waited, among the reviews you may read. Null when none of them waits. A waiting board review counts in waiting, but not here."},
                      "finishedLastHour": {"type": "integer"},
                      "queueP90Seconds": {"type": ["number", "null"], "description": "Queue wait at the 90th percentile over the last 7 days, in seconds. Null when no queue wait was measured in that time, or when the figure is withheld: it rests on 1 to 4 reviews, or it differs from another timing figure by 1 to 4 reviews."},
                      "dispatch": {"type": ["object", "null"], "additionalProperties": false,
                        "description": "This workspace's due reviews that the dispatch holds, counted by reason. The reason can come from load on a review pool that other workspaces share. Null when the server has no dispatch facts.",
                        "required": ["starting", "admitted", "full", "congested", "spacing"],
                        "properties": {
                          "starting": {"type": "integer", "description": "Held because a started review sandbox has not claimed its run yet. A high count with no finished reviews points to sandboxes that cannot start."},
                          "admitted": {"type": "integer", "description": "The pool would take these, and each waits for its turn in a dispatch pass. Normal pacing, not reviews that run."},
                          "full": {"type": "integer", "description": "Held because the pool has no free session. Capacity is busy."},
                          "congested": {"type": "integer", "description": "Held because the pool's model calls are congested. Capacity is busy."},
                          "spacing": {"type": "integer", "description": "Held to space out the pool's starts. Normal pacing."}}}}},
                   {"type": "object", "additionalProperties": false, "required": ["heldForBudget"],
                    "properties": {"heldForBudget": {"type": "integer"}}},
                   {"type": "object", "additionalProperties": false, "required": ["practicesStopped", "slugs"],
                    "properties": {
                      "practicesStopped": {"type": "integer", "description": "How many practices the problem stops, of those that Hephaestus reviews"},
                      "slugs": {"type": "array", "maxItems": 20, "items": {"type": "string"}, "description": "The slugs of the first 20 of them"}}},
                   {"type": "object", "additionalProperties": false, "required": ["deliveryStatus"],
                    "properties": {"deliveryStatus": {"type": "string", "enum": ["PAUSED"]}}},
                   {"type": "object", "additionalProperties": false, "required": ["practicesInUse", "practicesOff"],
                    "properties": {"practicesInUse": {"type": "integer"}, "practicesOff": {"type": "integer"}}},
                   {"type": "object", "additionalProperties": false, "required": ["selectedRepositories", "selectedPeople"],
                    "description": "The review scope selects none of the monitored repositories, or none of the eligible people. Work without a repository or a person, such as a Slack thread or an Outline document, is still reviewed.",
                    "properties": {"selectedRepositories": {"type": "integer"}, "selectedPeople": {"type": "integer"}}}
                 ]}}}}}}
        """;

    private final ReviewHealthService health;
    private final McpSchema.Tool definition;

    GetReviewHealthTool(ReviewHealthService health, JsonMapper jsonMapper) {
        this.health = health;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_health",
                "Get review health",
                "Use this first to check whether Hephaestus is working for the workspace and what to act on."
                        + " It gives current problems with review operation or workspace configuration, and names the"
                        + " practices whose reviews a problem stops."
                        + " An empty list means no known problem. Individual reviews can still fail."
                        + " Follow drillDown to get_review_queue, get_review_settings,"
                        + " get_feedback_settings, or list_practices."
                        + " Use get_review_timing to inspect stage times.",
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
        return McpTools.result(new Result(health.health(
                WorkspaceContextHolder.getContext(),
                SecurityUtils.getCurrentAccountId()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)))));
    }

    record Result(List<Problem> problems) {}
}
