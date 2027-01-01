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
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeComparisonController.class, method = "start", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class StartPracticeComparisonTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["caseRef","practiceVersionIds","requestKey"],"properties":{
              "caseRef":{"type":"string","format":"uuid"},
              "requestKey":{"type":"string","format":"uuid"},
              "practiceVersionIds":{"type":"array","minItems":1,"maxItems":2,"uniqueItems":true,"description":"One test runs for each version","items":{"type":"string","pattern":"^[1-9][0-9]{0,18}$"}}}}
            """;

    private final TrialComparisons comparisons;
    private final WorkspaceAdminAssurance assurance;
    private final Validator validator;
    private final JsonMapper json;
    private final McpSchema.Tool definition;

    StartPracticeComparisonTool(
            TrialComparisons comparisons,
            WorkspaceAdminAssurance assurance,
            Validator validator,
            JsonMapper jsonMapper) {
        this.comparisons = comparisons;
        this.assurance = assurance;
        this.validator = validator;
        this.json = McpTools.withNulls(jsonMapper);
        this.definition = McpTools.writeTool(
                jsonMapper,
                new McpTools.Text(
                        "start_practice_comparison",
                        "Test practice versions on saved work",
                        "Test one or two versions on the same saved work, one test for each. The trials can cost money. "
                                + "They send no feedback. For a retry, use the same requestKey and inputs. "
                                + "Tests can wait until others of the workspace end. Use get_practice_trial for each result."),
                INPUT_SCHEMA,
                McpComparison.SCHEMA,
                McpTools.Effect.ADDS);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    @AuditExempt(reason = "A comparison records its requester and changes no configuration")
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var key = McpComparison.id(arguments, "requestKey");
        var body = new HashMap<>(arguments);
        body.remove("requestKey");
        var request = McpTools.input(json, validator, body, ComparisonRequestDTO.class);
        assurance.require(true);
        var result = comparisons.start(
                PersonAct.fromPrincipal(), WorkspaceContextHolder.getContext().id(), key, request);
        return McpTools.result(McpComparison.of(result.comparisonId(), result.reviewIds()));
    }
}
