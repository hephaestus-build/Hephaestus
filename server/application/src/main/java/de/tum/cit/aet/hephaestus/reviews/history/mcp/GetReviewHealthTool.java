package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewHealthService;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Problem;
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
                 "code": {"type": "string", "enum": ["RUN_STALLED", "QUEUE_STALLED", "REVIEWS_OFF", "AUTOMATIC_REVIEWS_OFF", "NO_MODEL", "UNOFFERED_CAPABILITIES", "UNCAPTURABLE_READS", "COMMENTS_OFF", "NOTHING_IN_SCOPE"],
                   "description": "REVIEWS_OFF means the workspace settings prevent the Workflow from starting. AUTOMATIC_REVIEWS_OFF means only requests can start the Workflow. NO_MODEL means a Workflow needs a model and none is ready. UNOFFERED_CAPABILITIES means no tool supports the kind of work or the roles. UNCAPTURABLE_READS means no tool with those roles can read all required parts. COMMENTS_OFF means reviews run without comments."},
                 "severity": {"type": "string", "enum": ["CRITICAL", "WARNING"]},
                 "drillDown": {"type": "string", "enum": ["get_review_queue", "get_review_settings", "get_mentoring_settings", "get_workflow_adoption"]},
                 "evidence": {"oneOf": [
                   {"type": "object", "additionalProperties": false,"required":["stalledRuns"],"properties":{"stalledRuns":{"type":"integer"}}},
                   {"type": "object", "additionalProperties": false,
                    "required": ["waiting", "oldestWaitSeconds", "finishedLastHour", "queueP90Seconds"],
                    "properties": {
                      "waiting": {"type": "integer"},
                      "oldestWaitSeconds": {"type": ["number", "null"], "description": "How long the oldest waiting review has waited, among the reviews you may read. Null when none of them waits. A waiting board review counts in waiting, but not here."},
                      "finishedLastHour": {"type": "integer"},
                      "queueP90Seconds": {"type": ["number", "null"], "description": "Queue wait at the 90th percentile over the last 7 days, in seconds. Null when no queue wait was measured in that time, or when the figure is withheld: it rests on 1 to 4 reviews, or it differs from another timing figure by 1 to 4 reviews."}}},
                   {"type": "object", "additionalProperties": false, "required": ["workflowsStopped", "workflowKeys"],
                    "properties": {
                      "workflowsStopped": {"type": "integer", "description": "How many active Workflows the problem stops"},
                      "workflowKeys": {"type": "array", "maxItems": 20, "items": {"type": "string"}, "description": "The keys of the first 20 Workflows"}}},
                   {"type": "object", "additionalProperties": false, "required": ["offForOrganization"],
                    "properties": {"offForOrganization": {"type": "boolean", "description": "True when only an admin of the instance can turn comments on"}}},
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
                        + " Workflows that a problem stops."
                        + " An empty list means no known problem. Individual reviews can still fail."
                        + " Follow drillDown to get_review_queue, get_review_settings,"
                        + " get_mentoring_settings, or get_workflow_adoption."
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
