package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsController;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_practice_settings}: the workspace's default feedback mode and its switch for the copy on the work. */
@Component
@McpToolFor(
        controller = PracticeSettingsController.class,
        method = "getPracticeSettings",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetPracticeSettingsTool implements McpTool {

    private final PracticeSettingsService settings;
    private final McpSchema.Tool definition;

    GetPracticeSettingsTool(PracticeSettingsService settings, JsonMapper jsonMapper) {
        this.settings = settings;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_practice_settings",
                "Get practice settings",
                "Returns the feedback mode of every practice and group in this workspace that sets none, and whether"
                        + " that default lets a copy of the feedback appear on the work.",
                McpTools.NO_INPUT,
                PracticeSettingsProjection.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(PracticeSettingsProjection.of(settings.get(WorkspaceContextHolder.getContext())));
    }
}
