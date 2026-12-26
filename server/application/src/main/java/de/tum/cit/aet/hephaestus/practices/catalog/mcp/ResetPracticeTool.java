package de.tum.cit.aet.hephaestus.practices.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeCatalogController;
import de.tum.cit.aet.hephaestus.practices.practice.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code reset_practice}: returns a catalog practice to its catalog version, as {@code PracticeCatalogController.reset} does. */
@Component
@McpToolFor(controller = PracticeCatalogController.class, method = "reset", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ResetPracticeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "resetEtag"], "additionalProperties": false,
             "properties": {"slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
                            "resetEtag": {"type": "string", "description": "The resetEtag that preview_practice_reset returned"}}}
            """;

    private final PracticeReleaseService releases;
    private final CatalogOriginPresenter presenter;
    private final McpSchema.Tool definition;

    ResetPracticeTool(PracticeReleaseService releases, CatalogOriginPresenter presenter, JsonMapper jsonMapper) {
        this.releases = releases;
        this.presenter = presenter;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "reset_practice",
                        "Reset a practice to the catalog",
                        "Returns a practice that came from the catalog to the catalog version that preview_practice_reset"
                                + " showed, and drops the workspace's changes to it. If the practice or the catalog changed"
                                + " since the preview, it changes nothing. It also moves the practice back into its"
                                + " catalog group. Before you reset, keep what get_practice returns: undo the reset with"
                                + " update_practice and that definition, and with move_practice_to_group and that"
                                + " groupSlug. A proposed version applies only when an admin approves it in Practice setup in the web app."),
                INPUT_SCHEMA,
                McpProjections.PRACTICE_SCHEMA,
                McpTools.Effect.REPLACES);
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
        var reset = releases.reset(
                context,
                McpTools.requiredString(arguments, "slug"),
                EntityTagPrecondition.parse(McpTools.requiredString(arguments, "resetEtag")));
        return McpTools.result(McpProjections.Practice.of(presenter.present(context.id(), reset)));
    }
}
