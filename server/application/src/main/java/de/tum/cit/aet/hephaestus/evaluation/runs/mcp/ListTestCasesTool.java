package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseController;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseLibrary;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = TestCaseController.class, method = "list", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListTestCasesTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"properties":{
              "cursor":{"type":"string","minLength":1,"maxLength":128},
              "size":{"type":"integer","minimum":1,"maximum":50,"default":20}}}
            """;
    private final TestCaseLibrary library;
    private final JsonMapper json;

    ListTestCasesTool(TestCaseLibrary library, JsonMapper jsonMapper) {
        this.library = library;
        this.json = jsonMapper;
    }

    @Override
    public McpSchema.Tool definition() {
        return McpTools.readTool(
                json,
                "list_test_cases",
                "List your test cases",
                "List saved work and expected answers, newest first. Notes require practices:write. "
                        + "Use nextCursor until it is null, even after an empty page." + McpTools.OUTSIDE_TEXT,
                INPUT_SCHEMA,
                "{\"type\":\"object\"}");
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var page = library.listTestCases(
                WorkspaceContextHolder.getContext().id(),
                arguments.containsKey("cursor") ? McpTools.requiredString(arguments, "cursor") : null,
                McpTools.optionalInt(arguments, "size", 20));
        return McpTools.result(McpTools.fields(json, page));
    }
}
