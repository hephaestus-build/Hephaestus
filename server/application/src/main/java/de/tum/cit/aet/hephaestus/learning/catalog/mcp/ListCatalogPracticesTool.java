package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionController;
import de.tum.cit.aet.hephaestus.learning.catalog.adoption.CatalogAdoptionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code list_catalog_practices}: what the catalog offers this workspace, as {@code CatalogAdoptionController.list}
 * reads it. A row names and places each practice; {@code preview_catalog_practice} returns its text, so the whole
 * catalog fits a client's tool output (ADR 0110, Update 2026-11-30).
 */
@Component
@McpToolFor(controller = CatalogAdoptionController.class, method = "list", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
public class ListCatalogPracticesTool implements McpTool {

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["practices"], "additionalProperties": false,
             "properties": {"practices": {"type": "array", "items": {
               "type": "object", "required": ["slug", "name", "kind", "groupSlug", "groupName", "availability", "reviewedBy"],
               "additionalProperties": false,
               "properties": {"slug": {"type": "string"}, "name": {"type": "string"}, "kind": {"type": "string"},
                              "groupSlug": {"type": ["string", "null"]}, "groupName": {"type": ["string", "null"]},
                              "availability": {"type": "string"}, "reviewedBy": {"type": "string"}}}}}}
            """;

    private final CatalogAdoptionService adoption;
    private final McpSchema.Tool definition;

    ListCatalogPracticesTool(CatalogAdoptionService adoption, JsonMapper jsonMapper) {
        this.adoption = adoption;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_catalog_practices",
                "List catalog practices",
                "Lists the practices that the catalog offers this workspace and whether each can be added."
                        + " preview_catalog_practice returns the text of one practice.",
                McpTools.NO_INPUT,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        List<Practice> rows = adoption.list(WorkspaceContextHolder.getContext()).stream()
                .map(practice -> new Practice(
                        practice.slug(),
                        practice.name(),
                        practice.kind(),
                        practice.groupSlug(),
                        practice.groupName(),
                        practice.availability().name(),
                        practice.reviewedBy().by().name()))
                .toList();
        return McpTools.result(new Result(rows));
    }

    public record Result(List<Practice> practices) {}

    public record Practice(
            String slug,
            String name,
            String kind,
            @Nullable String groupSlug,
            @Nullable String groupName,
            String availability,
            String reviewedBy) {}
}
