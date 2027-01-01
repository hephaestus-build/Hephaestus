package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionController;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionService;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.mcp.McpProjections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code adopt_catalog_group}: adopts a catalog group exactly as previewed, as {@code CatalogAdoptionController.adoptGroup} does. */
@Component
@McpToolFor(controller = CatalogAdoptionController.class, method = "adoptGroup", scope = McpScope.PRACTICES_PUBLISH)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
public class AdoptCatalogGroupTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["slug", "previewEtag"], "additionalProperties": false,
             "properties": {"slug": {"type": "string", "pattern": "^[a-z0-9][a-z0-9-]{0,63}$"},
                            "previewEtag": {"type": "string", "description": "The previewEtag that preview_catalog_group returned"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["added", "moved"], "additionalProperties": false,
             "properties": {"added": {"type": "array", "items": %1$s}, "moved": {"type": "array", "items": %1$s}}}
            """.formatted(McpProjections.PRACTICE_SCHEMA);

    private final CatalogAdoptionService adoption;
    private final CatalogOriginPresenter presenter;
    private final McpSchema.Tool definition;

    AdoptCatalogGroupTool(CatalogAdoptionService adoption, CatalogOriginPresenter presenter, JsonMapper jsonMapper) {
        this.adoption = adoption;
        this.presenter = presenter;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "adopt_catalog_group",
                        "Add a catalog group",
                        "Requires practices:publish. Adds the available practices and moves existing practices into the group"
                                + " as preview_catalog_group showed. If the catalog or workspace changed, preview again."
                                + " Before you adopt, keep the group of each practice from list_practices."
                                + " Use remove_practice for each added practice and move_practice_to_group to restore earlier groups."
                                + " A group that the adoption created stays."),
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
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
        var result = adoption.adoptGroup(
                context, McpTools.requiredString(arguments, "slug"), McpTools.requiredString(arguments, "previewEtag"));
        return McpTools.result(new Result(
                result.added().stream()
                        .map(practice ->
                                McpProjections.Practice.afterPublication(presenter.present(context.id(), practice)))
                        .toList(),
                result.moved().stream()
                        .map(practice ->
                                McpProjections.Practice.afterPublication(presenter.present(context.id(), practice)))
                        .toList()));
    }

    record Result(List<McpProjections.Practice> added, List<McpProjections.Practice> moved) {}
}
