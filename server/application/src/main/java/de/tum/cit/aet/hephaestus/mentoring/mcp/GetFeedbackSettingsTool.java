package de.tum.cit.aet.hephaestus.mentoring.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsController;
import de.tum.cit.aet.hephaestus.mentoring.settings.FeedbackSettingsService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_feedback_settings}: whether the workspace sends feedback. */
@Component
@McpToolFor(
        controller = FeedbackSettingsController.class,
        method = "getFeedbackSettings",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetFeedbackSettingsTool implements McpTool {

    private final FeedbackSettingsService settings;
    private final McpSchema.Tool definition;

    GetFeedbackSettingsTool(FeedbackSettingsService settings, JsonMapper jsonMapper) {
        this.settings = settings;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_feedback_settings",
                "Get feedback settings",
                "Returns whether the delivery of feedback in this workspace is active or paused.",
                McpTools.NO_INPUT,
                FeedbackSettingsProjection.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(FeedbackSettingsProjection.of(settings.get(WorkspaceContextHolder.getContext())));
    }
}
