package de.tum.cit.aet.hephaestus.reviews.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.PracticeTrialService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The complete structured content returned by both trial tools, including the required null fields. */
public final class McpTrialFixtures {
    private McpTrialFixtures() {}

    public static JsonNode response(JsonMapper mapper, PracticeTrialService.ClientTrial read) {
        return McpTools.withNulls(mapper).valueToTree(McpTrial.of(read));
    }
}
