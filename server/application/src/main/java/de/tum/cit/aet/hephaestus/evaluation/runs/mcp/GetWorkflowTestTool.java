package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.runs.CalibrationController;
import de.tum.cit.aet.hephaestus.evaluation.runs.ItemTests;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code get_workflow_test}: reads a trial as {@code CalibrationController.itemTest} does, as trial output. It reads, but
 * trial output needs {@code practices:write} (ADR 0110, update of 2026-11-16).
 */
@Component
@McpToolFor(controller = CalibrationController.class, method = "itemTest", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetWorkflowTestTool implements McpTool {

    private static final String INPUT_SCHEMA = """
            {"type": "object", "required": ["testId"], "additionalProperties": false,
             "properties": {"testId": {"type": "string", "format": "uuid", "description": "The review ID in itemTests from run_workflow_tests"}}}
            """;

    private final ItemTests trials;
    private final McpWriteAccess access;
    private final JsonMapper json;
    private final McpSchema.Tool definition;

    GetWorkflowTestTool(ItemTests trials, McpWriteAccess access, JsonMapper jsonMapper) {
        this.trials = trials;
        this.access = access;
        this.json = McpTools.withNulls(jsonMapper);
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_workflow_test",
                "Read an item test",
                "Read the status of your test and what the practice found."
                        + " Call get_workflow_test again while the status is not final."
                        + " If you lost the test ID, repeat run_workflow_tests with the same requestKey and inputs."
                        + McpItemTest.DESCRIPTION,
                INPUT_SCHEMA,
                McpItemTest.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        UUID id;
        try {
            id = UUID.fromString(McpTools.requiredString(arguments, "testId"));
        } catch (IllegalArgumentException unreadable) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument testId must be a test ID.", unreadable);
        }
        var workspace = WorkspaceContextHolder.getContext();
        long account = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        var trial = trials.get(workspace.id(), id, account);
        // Recheck the grant and role after the provider read, before disclosing the result.
        access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
        var read = trials.forClient(workspace.id(), trial, account);
        return McpTools.result(json.convertValue(McpItemTest.of(read), Map.class));
    }
}
