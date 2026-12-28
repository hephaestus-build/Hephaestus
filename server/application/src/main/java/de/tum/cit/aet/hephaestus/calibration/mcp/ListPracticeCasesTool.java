package de.tum.cit.aet.hephaestus.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeCaseController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@McpToolFor(controller = PracticeCaseController.class, method = "list", scope = McpScope.PRACTICES_WRITE)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListPracticeCasesTool implements McpTool {
    private static final String INPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"properties":{
              "cursor":{"type":"string","minLength":1,"maxLength":128},
              "size":{"type":"integer","minimum":1,"maximum":50,"default":20}}}
            """;
    private static final String OUTPUT_SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["cases","nextCursor"],"properties":{
              "nextCursor":{"type":["string","null"]},
              "cases":{"type":"array","items":{"type":"object","additionalProperties":false,
                "required":["caseRef","itemId","capturedAt","expiresAt"],"properties":{
                  "caseRef":{"type":"string"},"itemId":{"type":"string"},
                  "capturedAt":{"type":"string"},"expiresAt":{"type":"string"}}}}}}
            """;

    private final SavedCases cases;
    private final McpSchema.Tool definition;

    ListPracticeCasesTool(SavedCases cases, JsonMapper jsonMapper) {
        this.cases = cases;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_practice_cases",
                "Find your saved work",
                "List your available cases, newest first. If you lost the response to save_practice_case, "
                        + "find the caseRef by itemId and capture time before you save again. "
                        + "Pass nextCursor as cursor until nextCursor is null, even after an empty page.",
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        var page = cases.list(
                PersonAct.fromPrincipal(),
                WorkspaceContextHolder.getContext().id(),
                arguments.containsKey("cursor") ? McpTools.requiredString(arguments, "cursor") : null,
                McpTools.optionalInt(arguments, "size", 20));
        return McpTools.result(new Page(
                page.content().stream()
                        .map(saved -> new Entry(
                                saved.caseRef().toString(),
                                saved.itemId(),
                                saved.capturedAt().toString(),
                                saved.expiresAt().toString()))
                        .toList(),
                page.nextCursor()));
    }

    record Entry(String caseRef, String itemId, String capturedAt, String expiresAt) {}

    record Page(List<Entry> cases, @Nullable String nextCursor) {}
}
