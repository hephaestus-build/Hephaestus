package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseController;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseLibrary;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = TestCaseController.class, method = "save", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SaveTestCaseTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["practiceSlug"],"properties":{
                "practiceSlug":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},
                "practiceVersionId":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},
                "itemId":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},
                "itemUrl":{"type":"string","maxLength":2048},
              "note":{"type":"string","maxLength":4000}}}
            """;
    private static final String OUTPUT_SCHEMA = "{\"type\":\"object\"}";

    private final TestCaseLibrary library;
    private final Validator validator;
    private final JsonMapper json;
    private final McpSchema.Tool definition;

    SaveTestCaseTool(TestCaseLibrary library, Validator validator, JsonMapper jsonMapper) {
        this.library = library;
        this.validator = validator;
        this.json = McpTools.withNulls(jsonMapper);
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "save_test_case",
                        "Save work for practice tests",
                        "Save one private copy of the exact work to try different versions of a practice on it. "
                                + "Give the practice and either the item ID or its address. "
                                + "practiceVersionId determines which sources to save. "
                                + "Use a version whose sources include those of every version you want to compare. "
                                + "If the answer is lost, use list_test_cases before you save again. "
                                + "An optional note stays private and never goes to the check. No test starts. "
                                + "Use id in cases with plan_workflow_tests or as caseId with delete_test_case."),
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
    @AuditExempt(reason = "A private case changes no workspace settings")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var trial = new HashMap<>(arguments);
        var body = new HashMap<String, Object>();
        if (trial.containsKey("note")) body.put("note", trial.remove("note"));
        body.put("trial", trial);
        var request = McpTools.input(json, validator, body, SaveCaseRequestDTO.class);
        var saved = library.saveTestCase(WorkspaceContextHolder.getContext().id(), request);
        var fields = new LinkedHashMap<>(McpTools.fields(json, saved));
        fields.keySet().retainAll(Set.of("id", "itemId", "itemVersion", "capturedAt", "expiresAt", "expectations"));
        return McpTools.result(fields);
    }
}
