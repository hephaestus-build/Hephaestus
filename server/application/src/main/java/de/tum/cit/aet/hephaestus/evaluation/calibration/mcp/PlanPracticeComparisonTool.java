package de.tum.cit.aet.hephaestus.evaluation.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeComparisonController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.TrialComparisons;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(
        controller = PracticeComparisonController.class,
        method = "plan",
        scope = McpScope.PRACTICES_WRITE,
        savesNothing = true)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class PlanPracticeComparisonTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["caseRef","practiceVersionIds"],"properties":{
              "caseRef":{"type":"string","format":"uuid"},
              "practiceVersionIds":{"type":"array","minItems":1,"maxItems":2,"uniqueItems":true,"description":"One test runs for each version","items":{"type":"string","pattern":"^[1-9][0-9]{0,18}$"}}}}
            """;
    private static final String OUTPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["estimatedCost","currency","versions","limitations"],
             "properties":{"estimatedCost":{"type":["number","null"],"description":"Null when the cost cannot be estimated. It can still cost money."},
               "currency":{"type":"string"},"limitations":{"type":"array","items":{"type":"string"}},"versions":{"type":"array","items":{"type":"object","additionalProperties":false,
                 "required":["practiceVersionId","version","scope","model"],"properties":{
                 "practiceVersionId":{"type":"string"},"version":{"type":"integer"},"scope":{"type":"string"},
                 "model":{"type":"string"}}}}}}
            """;

    private final TrialComparisons comparisons;
    private final WorkspaceAdminAssurance assurance;
    private final Validator validator;
    private final JsonMapper json;
    private final McpSchema.Tool definition;

    PlanPracticeComparisonTool(
            TrialComparisons comparisons,
            WorkspaceAdminAssurance assurance,
            Validator validator,
            JsonMapper jsonMapper) {
        this.comparisons = comparisons;
        this.assurance = assurance;
        this.validator = validator;
        this.json = McpTools.withNulls(jsonMapper);
        this.definition = McpTools.readTool(
                jsonMapper,
                "plan_practice_comparison",
                "Estimate the cost of a practice comparison",
                "Estimate the cost of testing one or two versions on the same saved work. Nothing starts. "
                        + "The actual cost can differ. start_practice_comparison needs no estimate.",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "A price estimate changes no work and starts no trial")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var request = McpTools.input(json, validator, arguments, ComparisonRequestDTO.class);
        assurance.require(true);
        var plan = comparisons.plan(
                PersonAct.fromPrincipal(), WorkspaceContextHolder.getContext().id(), request);
        return McpTools.result(plan);
    }
}
