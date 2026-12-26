package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewSettingsController;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code get_review_settings}: who and what Hephaestus reviews, as {@code PracticeReviewSettingsController} reads it. */
@Component
@McpToolFor(
        controller = PracticeReviewSettingsController.class,
        method = "getPracticeReviewSettings",
        scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetReviewSettingsTool implements McpTool {

    private final PracticeReviewSettingsService settings;
    private final McpSchema.Tool definition;

    GetReviewSettingsTool(PracticeReviewSettingsService settings, JsonMapper jsonMapper) {
        this.settings = settings;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_review_settings",
                "Get review settings",
                "Returns the repositories and people that Hephaestus reviews in this workspace, and whether feedback"
                        + " delivery is paused. get_practice_settings returns the default feedback mode. People are"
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
