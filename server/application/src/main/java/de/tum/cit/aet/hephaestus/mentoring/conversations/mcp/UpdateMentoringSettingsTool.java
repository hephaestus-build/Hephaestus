package de.tum.cit.aet.hephaestus.mentoring.conversations.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSettingsController;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSettingsService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.UpdateConversationsRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code update_mentoring_settings}: turns conversations on or off, as {@code MentoringSettingsController} saves it. */
@Component
@McpToolFor(
        controller = MentoringSettingsController.class,
        method = "updateMentoringSettings",
        scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class UpdateMentoringSettingsTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false, "minProperties": 1,
             "properties": {
               "sharedConversations": {"type": "boolean", "description": "false: Hephaestus writes nothing on work and in channels, and reviews still run"},
               "privateConversations": {"type": "boolean", "description": "false: nobody writes with Hephaestus alone, and earlier messages stay readable"}}}
            """;

    private final MentoringSettingsService settings;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    UpdateMentoringSettingsTool(MentoringSettingsService settings, JsonMapper jsonMapper, Validator validator) {
        this.settings = settings;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "update_mentoring_settings",
                        "Update mentoring settings",
                        "Turns the shared or the private conversations of this workspace on or off. A switch that you"
                                + " leave out stays as it is. Turning one on again sends nothing from before."),
                INPUT_SCHEMA,
                MentoringSettingsProjection.SCHEMA,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "MENTORING_SETTINGS")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var change = McpTools.input(jsonMapper, validator, arguments, UpdateConversationsRequestDTO.class);
        return McpTools.result(
                MentoringSettingsProjection.of(settings.update(WorkspaceContextHolder.getContext(), change)));
    }
}
