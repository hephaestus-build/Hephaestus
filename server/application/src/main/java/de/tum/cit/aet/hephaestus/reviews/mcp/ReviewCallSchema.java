package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ReviewCallSchema {
    private static final String REQUIRED = """
        "id","parentId","kind","practiceSlug","phase","label","state","model","startedAt","endedAt",
        "inputTokens","outputTokens","failureReason","contentState"
        """;
    private static final String PROPERTIES = """
        "id": {"type":"string","format":"uuid"},
        "parentId": {"type":["string","null"]},
        "kind": {"enum":["AGENT","WORKFLOW"]},
        "practiceSlug":{"type":["string","null"]},
        "phase":{"type":["string","null"]},
        "label":{"type":["string","null"]},
        "state":{"enum":["RUNNING","SUCCEEDED","FAILED","STOPPED"]},
        "model":{"enum":["quick","strong",null]},
        "startedAt":{"type":"string"},
        "endedAt":{"type":["string","null"]},
        "inputTokens":{"type":"integer"},
        "outputTokens":{"type":"integer"},
        "failureReason":{"type":["string","null"]},
        "contentState":{"enum":["KEPT","DELETED","HIDDEN"]}
        """;

    static final String ROW = schema("", "");
    static final String OPENED = schema("""
        ,"answer","refused","failure","log"
        """, """
        ,"answer":{},
        "refused":{"type":"array","items":{"type":"object","required":["answer","reason"],
          "properties":{"answer":{},"reason":{"type":"string"}}}},
        "failure":{"type":["object","null"],"required":["reason","message","at"],"properties":{
          "reason":{"type":"string"},"message":{"type":"string"},"at":{"type":["string","null"]}}},
        "log":{"type":"array","items":{"type":"string"}}
        """);

    private ReviewCallSchema() {}

    private static String schema(String required, String properties) {
        return """
            {"type":"object","additionalProperties":false,"required":[%s%s],"properties":{%s%s}}
            """.formatted(REQUIRED, required, PROPERTIES, properties);
    }

    static UUID id(Map<String, Object> arguments, String name) {
        try {
            return UUID.fromString(McpTools.requiredString(arguments, name));
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument " + name + " is not an id.", malformed);
        }
    }
}
