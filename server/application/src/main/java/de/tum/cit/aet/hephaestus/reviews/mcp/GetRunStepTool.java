package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistoryController;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@McpToolFor(controller = RunHistoryController.class, method = "step", scope = McpScope.PRACTICES_READ)
@RequiredArgsConstructor
class GetRunStepTool implements McpTool {
    private final RunHistory history;
    private final JsonMapper json;

    @Override
    public McpSchema.Tool definition() {
        return McpTools.readTool(
                json,
                "get_run_step",
                "Open a recorded step",
                "Open a recorded step. A Test also requires practices:write." + McpTools.OUTSIDE_TEXT
                        + McpTools.DETAIL_PAGING,
                """
                {"type":"object","additionalProperties":false,"required":["run","path"],"properties":{"run":{"type":"string","format":"uuid"},"cursor":{"type":"string"},"path":{"type":"string","pattern":"^[0-9a-f]{64}$","description":"The detailId from list_run_events"}}}
                """,
                "{\"type\":\"object\"}");
    }

    @Override
    @RequireWorkspaceAdminMembership
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var reader = new RunHistory.Reader(
                WorkspaceContextHolder.getContext().id(),
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                null,
                McpTools.callerHolds(McpScope.PRACTICES_WRITE));
        var run = McpTools.requiredId(arguments, "run");
        var result = history.step(reader, run, McpTools.requiredString(arguments, "path"));
        return McpTools.detail(json, McpTools.fields(json, result), arguments);
    }
}
