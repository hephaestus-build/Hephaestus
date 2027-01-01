package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionController;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionService;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code adopt_catalog_practice}: adds a catalog practice exactly as previewed, as {@code CatalogAdoptionController.adopt} does. */
@Component
@McpToolFor(controller = CatalogAdoptionController.class, method = "adopt", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class AdoptCatalogPracticeTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "previewEtag"], "additionalProperties": false,
             "properties": {"slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
                            "previewEtag": {"type": "string", "description": "The previewEtag that preview_catalog_practice returned"}}}
            """;

    private final CatalogAdoptionService adoption;
    private final CatalogOriginPresenter presenter;
    private final McpSchema.Tool definition;

    AdoptCatalogPracticeTool(CatalogAdoptionService adoption, CatalogOriginPresenter presenter, JsonMapper jsonMapper) {
        this.adoption = adoption;
        this.presenter = presenter;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "adopt_catalog_practice",
                        "Add a catalog practice",
                        "Requires practices:publish. Adds the practice as preview_catalog_practice showed it."
                                + " If the catalog or workspace changed, preview again. Use remove_practice to undo this action."
                                + " If the practice has review history, use set_practice_state with STOPPED instead."),
                INPUT_SCHEMA,
                McpProjections.PRACTICE_SCHEMA,
                McpTools.Effect.ADDS);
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
        var adopted = adoption.adopt(
                context, McpTools.requiredString(arguments, "slug"), McpTools.requiredString(arguments, "previewEtag"));
        return McpTools.result(McpProjections.Practice.afterPublication(presenter.present(context.id(), adopted)));
    }
}
