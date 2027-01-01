package de.tum.cit.aet.hephaestus.mentoring.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsController;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsService;
import de.tum.cit.aet.hephaestus.mentoring.settings.UpdateFeedbackSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code set_feedback_delivery}: pauses or resumes feedback, as {@code FeedbackSettingsController} saves it. */
@Component
@McpToolFor(
        controller = FeedbackSettingsController.class,
        method = "updateFeedbackSettings",
        scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetFeedbackDeliveryTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["etag", "deliveryStatus"], "additionalProperties": false,
             "properties": {
               "etag": {"type": "string", "description": "The etag that get_feedback_settings returned; nothing is saved if the settings changed since"},
               "deliveryStatus": {"enum": ["ACTIVE", "PAUSED"], "description": "PAUSED stops new feedback from leaving; ACTIVE resumes it"}}}
            """;

    private final FeedbackSettingsService settings;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    SetFeedbackDeliveryTool(FeedbackSettingsService settings, JsonMapper jsonMapper, Validator validator) {
        this.settings = settings;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_feedback_delivery",
                        "Pause or resume feedback",
                        "Pauses the delivery of new feedback in this workspace, or resumes it. Resuming never delivers"
                                + " feedback from an older revision. PAUSED and ACTIVE undo each other."),
                INPUT_SCHEMA,
                FeedbackSettingsProjection.SCHEMA,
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
        var input = McpTools.input(jsonMapper, validator, request, UpdateFeedbackSettingsRequestDTO.class);
        String etag = McpTools.requiredString(arguments, "etag");
        // The If-Match header carries the validator quoted. A client may send it without the quotes.
        String ifMatch = etag.startsWith("\"") || etag.startsWith("W/") ? etag : EntityTagPrecondition.format(etag);
        return McpTools.result(FeedbackSettingsProjection.of(
                settings.update(WorkspaceContextHolder.getContext(), input, EntityTagPrecondition.parse(ifMatch))));
    }
}
