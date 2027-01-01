package de.tum.cit.aet.hephaestus.reviews.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderText;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.groupdetail.ItemController;
import de.tum.cit.aet.hephaestus.reviews.runs.groupdetail.ProductItemDirectoryQuery;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code list_repositories}: the workspace's repositories, as the review scope editor reads them through {@code ItemController.list}. */
@Component
@McpToolFor(controller = ItemController.class, method = "list", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListRepositoriesTool implements McpTool {

    private static final int PAGE_SIZE = 100;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "properties": {"page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 100 repositories"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["repositories", "page", "hasMore"], "additionalProperties": false,
             "properties": {"page": {"type": "integer"}, "hasMore": {"type": "boolean"},
               "repositories": {"type": "array", "items": {"type": "object", "required": ["repositoryItemId", "provider", "name", "removedAt"],
                 "additionalProperties": false,
                 "properties": {"repositoryItemId": {"type": "string"}, "provider": {"type": ["string", "null"]},
                                "name": {"type": "string", "description": "Repository path, with the tool and host when needed. Unavailable work if the path is withheld."}, "removedAt": {"type": ["string", "null"]}}}}}}
            """;

    private final ProductItemDirectoryQuery directory;
    private final McpSchema.Tool definition;

    ListRepositoriesTool(ProductItemDirectoryQuery directory, JsonMapper jsonMapper) {
        this.directory = directory;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_repositories",
                "List repositories",
                "Lists the repositories of this workspace by item id, for choosing where Hephaestus reviews work.",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        int page = Math.max(0, McpTools.optionalInt(arguments, "page", 0));
        Page<ItemRefDTO> items =
                directory.repositories(WorkspaceContextHolder.getContext().id(), PageRequest.of(page, PAGE_SIZE));
        var names = ProviderText.list(
                items.getContent().stream().map(ItemRefDTO::reference).toList(), ProviderText.Detail.SHORT);
        List<Repository> rows = IntStream.range(0, names.size())
                .mapToObj(index -> {
                    var item = items.getContent().get(index);
                    return new Repository(
                            item.id(),
                            item.reference() instanceof ProviderReference.Visible visible
                                    ? visible.origin().provider()
                                    : null,
                            names.get(index),
                            McpTool.time(item.removedAt()));
                })
                .toList();
        return McpTools.result(new Result(rows, page, items.hasNext()));
    }

    record Result(List<Repository> repositories, int page, boolean hasMore) {}

    record Repository(
            String repositoryItemId,
            @Nullable String provider,
            String name,
            @Nullable String removedAt) {}
}
