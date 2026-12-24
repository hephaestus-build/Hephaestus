package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.practices.dto.SetPracticeStateRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code set_practice_state}: stops or resumes a practice, as {@code PracticeCatalogController.setState} does. */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "setState", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SetPracticeStateTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "state"], "additionalProperties": false,
             "properties": {
               "slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
               "state": {"enum": ["ACTIVE", "STOPPED"], "description": "STOPPED stops the practice, ACTIVE resumes it"}}}
            """;

    private final PracticeService practices;
    private final CatalogOriginPresenter presenter;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    SetPracticeStateTool(
            PracticeService practices, CatalogOriginPresenter presenter, JsonMapper jsonMapper, Validator validator) {
        this.practices = practices;
        this.presenter = presenter;
        this.jsonMapper = jsonMapper;
        this.validator = validator;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "set_practice_state",
                        "Stop or resume a practice",
                        "Stops a practice in use, or resumes a stopped one. A stopped practice starts no review and"
                                + " sends no feedback, and a queued review runs without it. A review that already runs"
                                + " finishes, and a scan that already runs skips the practice in the files that it has"
                                + " not started. The practice keeps its definition, results, feedback mode and group. A"
                                + " resume starts nothing by itself: a review queued before the stop leaves the practice"
                                + " out, and feedback that waited stays unsent. It also works for a practice edited in the"
                                + " practice repository, and a sync never resumes one. Undo it with this tool and the other state. A repeated call"
                                + " changes nothing. put_practice_in_use puts a draft practice in use."),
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
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        var input = McpTools.input(
                jsonMapper,
                validator,
                Map.of("state", McpTools.requiredString(arguments, "state")),
                SetPracticeStateRequestDTO.class);
        var changed = practices.setState(context, McpTools.requiredString(arguments, "slug"), input.state());
        return McpTools.result(McpProjections.Practice.of(presenter.present(context.id(), changed)));
    }
}
