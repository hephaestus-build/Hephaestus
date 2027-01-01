package de.tum.cit.aet.hephaestus.evaluation.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeComparisonController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.TrialComparisons;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeComparisonController.class, method = "get", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class GetPracticeComparisonTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["comparisonId"],"properties":{"comparisonId":{"type":"string","format":"uuid"}}}
            """;

    private final TrialComparisons comparisons;
    private final McpSchema.Tool definition;

    GetPracticeComparisonTool(TrialComparisons comparisons, JsonMapper jsonMapper) {
        this.comparisons = comparisons;
        this.definition = McpTools.readTool(
                jsonMapper,
                "get_practice_comparison",
                "Read a practice comparison",
                "Read the trial IDs of your comparison on saved work. Use get_practice_trial for each result. "
                        + "Not found can also mean access is paused. Do not start another comparison for that reason.",
                INPUT_SCHEMA,
                McpComparison.SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var id = McpComparison.id(arguments, "comparisonId");
        var report = comparisons.report(
                PersonAct.fromPrincipal(), WorkspaceContextHolder.getContext().id(), id);
        return McpTools.result(McpComparison.of(id, report.reviewIds()));
    }
}
