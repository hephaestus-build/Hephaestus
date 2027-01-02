package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.evaluation.runs.ItemTests;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The complete structured content returned by get_workflow_test, including the required null fields. */
public final class McpItemTestFixtures {
    private McpItemTestFixtures() {}

    public static JsonNode response(JsonMapper mapper, ItemTests.ClientTrial read) {
        return McpTools.withNulls(mapper).valueToTree(McpItemTest.of(read));
    }
}
