package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.core.mcp.McpTools;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The complete structured content returned by both trial tools, including the required null fields. */
public final class McpTrialFixtures {
    private McpTrialFixtures() {}

    public static JsonNode response(JsonMapper mapper, TrialDTO trial, boolean detail) {
        return McpTools.withNulls(mapper).valueToTree(McpTrial.of(trial, detail));
    }
}
