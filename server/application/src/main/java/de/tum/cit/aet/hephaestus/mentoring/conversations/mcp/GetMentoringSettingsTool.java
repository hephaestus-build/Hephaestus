package de.tum.cit.aet.hephaestus.mentoring.conversations.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSettingsController;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSettingsService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_mentoring_settings}: where Hephaestus takes part in conversations. */
@Component
@McpToolFor(
        controller = MentoringSettingsController.class,
        method = "getMentoringSettings",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetMentoringSettingsTool implements McpTool {

    private final MentoringSettingsService settings;
    private final McpSchema.Tool definition;

    GetMentoringSettingsTool(MentoringSettingsService settings, JsonMapper jsonMapper) {
        this.settings = settings;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_mentoring_settings",
                "Get mentoring settings",
                "Returns whether Hephaestus takes part in the shared and in the private conversations of this"
                        + " workspace. Reviews do not depend on it.",
                McpTools.NO_INPUT,
                MentoringSettingsProjection.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(MentoringSettingsProjection.of(settings.get(WorkspaceContextHolder.getContext())));
    }
}
