package de.tum.cit.aet.hephaestus.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeCaseController;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.review.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeCaseController.class, method = "save", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class SavePracticeCaseTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["practiceSlug"],"properties":{
                "practiceSlug":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},
                "practiceVersionId":{"type":"string","pattern":"^[1-9][0-9]*$"},
                "itemId":{"type":"string","pattern":"^[1-9][0-9]*$"},
                "itemUrl":{"type":"string","maxLength":2048},
                "submittedVersionId":{"type":"string","format":"uuid","description":"Submitted version of a team board"},
              "note":{"type":"string","maxLength":4000}}}
            """;
    private static final String OUTPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["caseRef","capturedAt","expiresAt"],
             "properties":{"caseRef":{"type":"string"},"capturedAt":{"type":"string"},"expiresAt":{"type":"string"}}}
            """;

    private final PracticeTrialService trials;
    private final Validator validator;
    private final JsonMapper json;
    private final McpSchema.Tool definition;

    SavePracticeCaseTool(PracticeTrialService trials, Validator validator, JsonMapper jsonMapper) {
        this.trials = trials;
        this.validator = validator;
        this.json = McpTools.withNulls(jsonMapper);
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "save_practice_case",
                        "Save work for practice tests",
                        "Save one private copy of the exact work to try different versions of a practice on it. "
                                + "Give the practice and either the item ID or its address. Use submittedVersionId for a submitted team board. "
                                + "practiceVersionId determines which sources to save. "
                                + "Use a version whose sources include those of every version you want to compare. "
                                + "If the answer is lost, use list_practice_cases before you save again. "
                                + "An optional note stays private and never goes to the check. No test starts. "
                                + "Use the caseRef with plan_practice_comparison or delete_practice_case."),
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
        if (trial.remove("submittedVersionId") != null) {
            trial.put("versionId", McpComparison.id(arguments, "submittedVersionId"));
        }
        body.put("trial", trial);
        var request = McpTools.input(json, validator, body, SaveCaseRequestDTO.class);
        var saved = trials.saveCase(WorkspaceContextHolder.getContext().id(), request);
        return McpTools.result(new Saved(
                saved.caseRef().toString(),
                saved.capturedAt().toString(),
                saved.expiresAt().toString()));
    }

    record Saved(String caseRef, String capturedAt, String expiresAt) {}
}
