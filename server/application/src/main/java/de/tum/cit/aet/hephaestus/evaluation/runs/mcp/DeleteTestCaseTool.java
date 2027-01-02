package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseController;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseLibrary;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = TestCaseController.class, method = "delete", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class DeleteTestCaseTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["caseId"],"properties":{"caseId":{"type":"string","format":"uuid"}}}
            """;
    private static final String OUTPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["deleted"],"properties":{"deleted":{"type":"boolean"}}}
            """;

    private final TestCaseLibrary cases;
    private final McpSchema.Tool definition;

    DeleteTestCaseTool(TestCaseLibrary cases, JsonMapper jsonMapper) {
        this.cases = cases;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "delete_test_case",
                        "Delete saved work",
                        "Delete your saved work, its note and its expected answer. Comparisons on it can no longer be read. "
                                + "Use the id from save_test_case as caseId. You cannot undo this deletion."),
                INPUT_SCHEMA,
                OUTPUT_SCHEMA,
                McpTools.Effect.REMOVES);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "Only the requester can delete a private case")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var id = id(arguments);
        cases.deleteTestCase(WorkspaceContextHolder.getContext().id(), id);
        return McpTools.result(new Deleted(true));
    }

    record Deleted(boolean deleted) {}

    private static UUID id(Map<String, Object> arguments) {
        String raw = McpTools.requiredString(arguments, "caseId");
        try {
            var id = UUID.fromString(raw);
            if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a UUID for caseId.", malformed);
        }
    }
}
