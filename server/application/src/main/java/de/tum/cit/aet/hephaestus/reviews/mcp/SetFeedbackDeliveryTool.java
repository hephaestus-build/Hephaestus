package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewSettingsController;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code set_feedback_delivery}: pauses or resumes feedback delivery, as the review settings update saves it. */
@Component
@McpToolFor(
        controller = PracticeReviewSettingsController.class,
        method = "updatePracticeReviewSettings",
        scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetFeedbackDeliveryTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["etag", "deliveryStatus"], "additionalProperties": false,
             "properties": {
               %s,
               "deliveryStatus": {"enum": ["ACTIVE", "PAUSED"], "description": "PAUSED stops new feedback from leaving; ACTIVE resumes it"}}}
            """.formatted(ReviewSettingsChanges.ETAG_PROPERTY);

    private final ReviewSettingsChanges changes;
    private final McpSchema.Tool definition;

    SetFeedbackDeliveryTool(ReviewSettingsChanges changes, JsonMapper jsonMapper) {
        this.changes = changes;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_feedback_delivery",
                        "Pause or resume feedback",
                        "Pauses the delivery of new feedback in this workspace, or resumes it. Resuming never delivers"
                                + " feedback from an older revision. PAUSED and ACTIVE undo each other."),
                INPUT_SCHEMA,
                ReviewSettingsProjection.SCHEMA,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_REVIEW_SETTINGS")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        Map<String, Object> request = new HashMap<>();
        request.put("deliveryStatus", arguments.get("deliveryStatus"));
        return changes.apply(arguments, request);
    }
}
