package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsController;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsField;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsService;
import de.tum.cit.aet.hephaestus.learning.practice.settings.UpdatePracticeSettingsRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code set_default_feedback_mode}: the workspace's default feedback mode, as {@code PracticeSettingsController} saves it. */
@Component
@McpToolFor(
        controller = PracticeSettingsController.class,
        method = "updatePracticeSettings",
        scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetDefaultFeedbackModeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["etag", "defaultFeedbackMode"], "additionalProperties": false,
             "properties": {
               "etag": {"type": "string", "description": "The etag that get_practice_settings returned; nothing is saved if the settings changed since"},
               "defaultFeedbackMode": {"enum": ["OFF", "ON_REQUEST", "AUTOMATIC", null],
                 "description": "The mode of every practice and group that sets none; null stores no default: nothing then posts on the work and the switch reads off"},
               "workCopyEnabled": {"type": ["boolean", "null"],
                 "description": "Whether a copy of the feedback may appear on the work. Omit or null leaves it as it is. With a null defaultFeedbackMode it is ignored and the switch is stored off"}}}
            """;

    private final PracticeSettingsService settings;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    SetDefaultFeedbackModeTool(PracticeSettingsService settings, JsonMapper jsonMapper, Validator validator) {
        this.settings = settings;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_default_feedback_mode",
                        "Set the default feedback mode",
                        "Sets the feedback mode of every practice and group in this workspace that sets none. A null"
                                + " mode stores no default: the workspace then posts nothing on the work, and the work copy"
                                + " switch is stored off. A change to a non-null mode keeps the current switch value"
                                + " unless you set workCopyEnabled. Undo it with this tool and the earlier"
                                + " defaultFeedbackModeOverride and workCopyEnabled from get_practice_settings."),
                INPUT_SCHEMA,
                PracticeSettingsProjection.SCHEMA,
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
            request.put("reset", List.of(PracticeSettingsField.DEFAULT_FEEDBACK_MODE.name()));
        } else {
            request.put("defaultFeedbackMode", mode);
            // A reset stores the switch off, so it takes no switch of its own.
            if (arguments.get("workCopyEnabled") != null) {
                request.put("workCopyEnabled", arguments.get("workCopyEnabled"));
            }
        }
        var input = McpTools.input(jsonMapper, validator, request, UpdatePracticeSettingsRequestDTO.class);
        String etag = McpTools.requiredString(arguments, "etag");
        // The If-Match header carries the validator quoted. A client may send it without the quotes.
        String ifMatch = etag.startsWith("\"") || etag.startsWith("W/") ? etag : EntityTagPrecondition.format(etag);
        return McpTools.result(PracticeSettingsProjection.of(
                settings.update(WorkspaceContextHolder.getContext(), input, EntityTagPrecondition.parse(ifMatch))));
    }
}
