package de.tum.cit.aet.hephaestus.reviews.triggers.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsService;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewSettingsController;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_review_settings}: who and what Hephaestus reviews, as {@code ReviewSettingsController} reads it. */
@Component
@McpToolFor(controller = ReviewSettingsController.class, method = "getReviewSettings", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewSettingsTool implements McpTool {

    private final ReviewSettingsService settings;
    private final McpSchema.Tool definition;

    GetReviewSettingsTool(ReviewSettingsService settings, JsonMapper jsonMapper) {
        this.settings = settings;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_settings",
                "Get review settings",
                "Returns the repositories and people that Hephaestus reviews in this workspace. People are"
                        + " named by account id; list_members maps them to provider logins.",
                McpTools.NO_INPUT,
                ReviewSettingsProjection.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        return McpTools.result(ReviewSettingsProjection.of(settings.getSettings(WorkspaceContextHolder.getContext())));
    }
}
