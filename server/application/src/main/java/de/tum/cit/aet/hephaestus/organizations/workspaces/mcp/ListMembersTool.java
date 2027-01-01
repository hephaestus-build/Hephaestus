package de.tum.cit.aet.hephaestus.organizations.workspaces.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipViews;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** {@code list_members}: the members, as {@code MembershipController.listMembers} reads them. */
@Component
@McpToolFor(controller = MembershipController.class, method = "listMembers", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListMembersTool implements McpTool {

    static final int PAGE_SIZE = 9;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "properties": {"page": {"type": "integer", "minimum": 0, "description": "Zero-based page of %d members"}}}
            """.formatted(PAGE_SIZE);

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["members", "page", "hasMore"], "additionalProperties": false,
             "properties": {"page": {"type": "integer"}, "hasMore": {"type": "boolean"},
               "members": {"type": "array", "items": {"type": "object",
                 "description": "One member with the fields of the Members page. account holds the id, the name and the provider logins"}}}}
            """;

    private final MembershipService memberships;
    private final MembershipViews views;
    private final JsonMapper jsonMapper;
    private final McpSchema.Tool definition;

    ListMembersTool(MembershipService memberships, MembershipViews views, JsonMapper jsonMapper) {
        this.memberships = memberships;
        this.views = views;
        this.jsonMapper = jsonMapper;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_members",
                "List members",
                "Lists the members of this workspace with their name, provider logins and role, and"
                        + " whether the review scope includes them."
                        + McpTools.OUTSIDE_TEXT,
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
        long workspaceId = WorkspaceContextHolder.getContext().id();
        int page = Math.max(0, McpTools.optionalInt(arguments, "page", 0));
        var found = views.page(
                workspaceId,
                memberships.listMembers(
                        workspaceId, null, null, false, PageRequest.of(page, PAGE_SIZE, Sort.by("joinedAt"))));
        return McpTools.pageResult(jsonMapper, new Result(found.getContent(), page, found.hasNext()));
    }

    record Result(List<WorkspaceMembershipDTO> members, int page, boolean hasMore) {}
}
