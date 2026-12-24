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
import de.tum.cit.aet.hephaestus.workspaces.spi.PracticeReviewField;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code set_default_feedback_mode}: the workspace's default feedback mode, as the review settings update saves it. */
@Component
@McpToolFor(
        controller = PracticeReviewSettingsController.class,
        method = "updatePracticeReviewSettings",
        scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetDefaultFeedbackModeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["etag", "defaultFeedbackMode"], "additionalProperties": false,
             "properties": {
               %s,
               "defaultFeedbackMode": {"enum": ["OFF", "ON_REQUEST", "AUTOMATIC", null],
                 "description": "The mode of every practice and group that sets none; null stores no default: nothing then posts on the work and the switch reads off"},
               "workCopyEnabled": {"type": ["boolean", "null"],
                 "description": "Whether a copy of the feedback may appear on the work. Omit or null leaves it as it is. With a null defaultFeedbackMode it is ignored and the switch is stored off"}}}
            """.formatted(ReviewSettingsChanges.ETAG_PROPERTY);

    private final ReviewSettingsChanges changes;
    private final McpSchema.Tool definition;

    SetDefaultFeedbackModeTool(ReviewSettingsChanges changes, JsonMapper jsonMapper) {
        this.changes = changes;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_default_feedback_mode",
                        "Set the default feedback mode",
                        "Sets the feedback mode of every practice and group in this workspace that sets none. A null"
                                + " mode stores no default: the workspace then posts nothing on the work, and the work copy"
                                + " switch is stored off whatever workCopyEnabled says. A mode alone does not turn the copy on"
                                + " the work on: set workCopyEnabled to true too. Turning it on while the workspace has no"
                                + " default stores AUTOMATIC. Undo it with this tool and the earlier"
                                + " defaultFeedbackModeOverride and workCopyEnabled from get_review_settings."),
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
        Object mode = arguments.get("defaultFeedbackMode");
        if (mode == null) {
            request.put("reset", List.of(PracticeReviewField.DEFAULT_FEEDBACK_MODE.name()));
        } else {
            request.put("defaultFeedbackMode", mode);
            // A reset stores the switch off, so it takes no switch of its own.
            if (arguments.get("workCopyEnabled") != null) {
                request.put("workCopyEnabled", arguments.get("workCopyEnabled"));
            }
        }
        return changes.apply(arguments, request);
    }
}
