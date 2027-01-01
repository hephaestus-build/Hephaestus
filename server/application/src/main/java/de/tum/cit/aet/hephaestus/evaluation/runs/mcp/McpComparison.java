package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Trial references for a comparison. Only get_practice_trial can open one trial's result. */
public record McpComparison(String comparisonId, List<String> trialIds) {
    static final String SCHEMA = """
            {"type":"object","additionalProperties":false,"required":["comparisonId","trialIds"],"properties":{
              "comparisonId":{"type":"string"},
              "trialIds":{"type":"array","items":{"type":"string"},"description":"One for each version, in their order. Use each with get_practice_trial."}}}
            """;

    static McpComparison of(UUID comparison, List<UUID> reviews) {
        return new McpComparison(
                comparison.toString(), reviews.stream().map(UUID::toString).toList());
    }

    public static UUID id(Map<String, Object> arguments, String name) {
        String raw = McpTools.requiredString(arguments, name);
        try {
            var id = UUID.fromString(raw);
            if (!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException();
            return id;
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a UUID for " + name + ".", malformed);
        }
    }
}
