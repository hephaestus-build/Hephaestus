package de.tum.cit.aet.hephaestus.evaluation.cases.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeCaseController;
import de.tum.cit.aet.hephaestus.evaluation.runs.mcp.McpComparison;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeCaseController.class, method = "delete", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class DeletePracticeCaseTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["caseRef"],"properties":{"caseRef":{"type":"string","format":"uuid"}}}
            """;
    private static final String OUTPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["deleted"],"properties":{"deleted":{"type":"boolean"}}}
            """;

    private final SavedCases cases;
    private final McpSchema.Tool definition;

    DeletePracticeCaseTool(SavedCases cases, JsonMapper jsonMapper) {
        this.cases = cases;
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "delete_practice_case",
                        "Delete saved work",
                        "Delete your saved work, its note and its expected answer. Comparisons on it can no longer be read. "
                                + "Use the caseRef from save_practice_case. You cannot undo this deletion."),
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
        var id = McpComparison.id(arguments, "caseRef");
        cases.delete(
                PersonAct.fromPrincipal(), WorkspaceContextHolder.getContext().id(), id);
        return McpTools.result(new Deleted(true));
    }

    record Deleted(boolean deleted) {}
}
