package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeFeedbackModeController;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SetFeedbackModeRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code set_practice_feedback_mode}: a practice's own feedback mode, as {@code PracticeFeedbackModeController.mode} sets
 * it.
 */
@Component
@McpToolFor(controller = PracticeFeedbackModeController.class, method = "mode", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetPracticeFeedbackModeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "feedbackMode"], "additionalProperties": false,
             "properties": {
               "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
               "feedbackMode": {"enum": ["OFF", "ON_REQUEST", "AUTOMATIC", null],
                 "description": "null makes the practice inherit its group's or the workspace's mode"},
               "workCopyEnabled": {"type": ["boolean", "null"],
                 "description": "Whether a copy of the feedback may appear on the work. Omit or null leaves it as it is. It applies only with a feedbackMode: a null feedbackMode resets the override and this switch, which reads true again"}}}
            """;

    private final PracticeService practices;
    private final CatalogOriginPresenter presenter;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    SetPracticeFeedbackModeTool(
            PracticeService practices, CatalogOriginPresenter presenter, JsonMapper jsonMapper, Validator validator) {
        this.practices = practices;
        this.presenter = presenter;
        this.jsonMapper = McpTools.withNulls(jsonMapper);
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_practice_feedback_mode",
                        "Set a practice's feedback mode",
                        "Sets how a practice's feedback reaches people: OFF, ON_REQUEST (reviewed, but never sent on the"
                                + " work or unasked) or AUTOMATIC, or null to inherit. Undo it with this tool and the"
                                + " earlier feedbackMode.override from get_practice. workCopyEnabled turns the copy on the"
                                + " work on or off for this practice and cannot turn on what a wider scope turned off."
                                + " It needs a feedbackMode, so changing only the switch of a practice that inherits its"
                                + " mode also sets the practice to that mode. A null feedbackMode resets the override and"
                                + " the switch, and ignores workCopyEnabled."),
                INPUT_SCHEMA,
                McpProjections.PRACTICE_SCHEMA,
                McpTools.Effect.CHANGES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_USAGE")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        Map<String, Object> request = new HashMap<>();
        request.put("feedbackMode", arguments.get("feedbackMode"));
        request.put("workCopyEnabled", arguments.get("workCopyEnabled"));
        var input = McpTools.input(jsonMapper, validator, request, SetFeedbackModeRequestDTO.class);
        var changed = practices.setFeedbackMode(
                context, McpTools.requiredString(arguments, "slug"), input.feedbackMode(), input.workCopyEnabled());
        return McpTools.result(McpProjections.Practice.of(presenter.present(context.id(), changed)));
    }
}
