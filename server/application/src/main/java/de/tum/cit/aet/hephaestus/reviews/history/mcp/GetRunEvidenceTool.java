package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistoryController;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@McpToolFor(controller = RunHistoryController.class, method = "evidence", scope = McpScope.PRACTICES_READ)
@RequiredArgsConstructor
class GetRunEvidenceTool implements McpTool {
    private final RunHistory history;
    private final RunToolAccess access;
    private final JsonMapper json;

    @Override
    public McpSchema.Tool definition() {
        return McpTools.readTool(
                json,
                "get_run_evidence",
                "Read the evidence coverage of a target",
                "Read the evidence coverage of a target. A Test also requires practices:write." + McpTools.OUTSIDE_TEXT
                        + McpTools.DETAIL_PAGING,
                """
                {"type":"object","additionalProperties":false,"required":["run","id"],"properties":{"run":{"type":"string","format":"uuid"},"cursor":{"type":"string"},"id":{"type":"string","format":"uuid","description":"The target from get_review"}}}
                """,
                "{\"type\":\"object\"}");
    }

    @Override
    @RequireWorkspaceAdminMembership
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var reader = access.reader();
        var run = McpTools.requiredId(arguments, "run");
        var result = history.evidence(reader, run, McpTools.requiredId(arguments, "id"));
        return McpTools.detail(json, McpTools.fields(json, result), arguments);
    }
}
