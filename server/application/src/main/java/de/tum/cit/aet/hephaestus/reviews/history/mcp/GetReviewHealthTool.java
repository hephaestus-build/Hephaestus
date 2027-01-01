package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Problem;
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
                 "code": {"type": "string", "enum": ["RUN_STALLED", "QUEUE_STALLED", "REVIEWS_OFF", "AUTOMATIC_REVIEWS_OFF", "NO_MODEL", "UNOFFERED_CAPABILITIES", "UNCAPTURABLE_READS", "COMMENTS_OFF", "FEEDBACK_OFF", "NOTHING_IN_SCOPE"],
                   "description": "REVIEWS_OFF: no review of the practices can start. Practice reviews are off, or the switch that a practice needs is off: a practice without a review event starts only when requested reviews are on. AUTOMATIC_REVIEWS_OFF: work activity does not start the practices, but requested, scheduled and backfill reviews do. NO_MODEL: no review model is ready. An admin changes these three in the web app: the first two on Review settings, the model on AI models. UNOFFERED_CAPABILITIES: the item kind does not offer an event or the About role that the practice names. UNCAPTURABLE_READS: Hephaestus cannot read a source that the practice declares for its item kind. These two stop reviews of an item of that kind. For these two, change the definition of each practice named in the evidence. COMMENTS_OFF: Hephaestus writes no comment on work, and reviews still run."},
                 "severity": {"type": "string", "enum": ["CRITICAL", "WARNING"]},
                 "drillDown": {"type": "string", "enum": ["get_review_queue", "get_review_settings", "get_mentoring_settings", "list_practices"]},
                 "evidence": {"oneOf": [
                   {"type": "object", "additionalProperties": false,"required":["stalledRuns"],"properties":{"stalledRuns":{"type":"integer"}}},
                   {"type": "object", "additionalProperties": false,
                    "required": ["waiting", "oldestWaitSeconds", "finishedLastHour", "queueP90Seconds"],
                    "properties": {
                      "waiting": {"type": "integer"},
                      "oldestWaitSeconds": {"type": ["number", "null"], "description": "How long the oldest waiting review has waited, among the reviews you may read. Null when none of them waits. A waiting board review counts in waiting, but not here."},
                      "finishedLastHour": {"type": "integer"},
                      "queueP90Seconds": {"type": ["number", "null"], "description": "Queue wait at the 90th percentile over the last 7 days, in seconds. Null when no queue wait was measured in that time, or when the figure is withheld: it rests on 1 to 4 reviews, or it differs from another timing figure by 1 to 4 reviews."}}},
                   {"type": "object", "additionalProperties": false, "required": ["practicesStopped", "slugs"],
                    "properties": {
                      "practicesStopped": {"type": "integer", "description": "How many practices the problem stops, of those that Hephaestus reviews"},
                      "slugs": {"type": "array", "maxItems": 20, "items": {"type": "string"}, "description": "The slugs of the first 20 of them"}}},
                   {"type": "object", "additionalProperties": false, "required": ["offForOrganization"],
                    "properties": {"offForOrganization": {"type": "boolean", "description": "True when only an admin of the instance can turn comments on"}}},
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
                        + " get_mentoring_settings, or list_practices."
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
