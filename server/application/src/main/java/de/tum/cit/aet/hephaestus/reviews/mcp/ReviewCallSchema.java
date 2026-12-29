package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ReviewCallSchema {
    private static final String REQUIRED = """
        "id","key","parentId","attempt","kind","practiceSlugs","phase","label","state","model","modelName",
        "effort","askedAt","startedAt","endedAt","modelCalls","inputTokens","cachedTokens","outputTokens","cost",
        "refusedAnswers","failureReason","contentState"
        """;
    private static final String PROPERTIES = """
        "id":{"type":"string","format":"uuid"},
        "key":{"type":["string","null"]},
        "parentId":{"type":["string","null"]},
        "attempt":{"type":["integer","null"]},
        "kind":{"enum":["AGENT","WORKFLOW"]},
        "practiceSlugs":{"type":"array","items":{"type":"string"}},
        "phase":{"type":["string","null"]},
        "label":{"type":["string","null"]},
        "state":{"enum":["RUNNING","SUCCEEDED","FAILED","STOPPED"]},
        "model":{"enum":["QUICK","STRONG",null]},
        "modelName":{"type":["string","null"]},
        "effort":{"enum":["LOW","MEDIUM","HIGH",null]},
        "askedAt":{"type":"string"},
        "startedAt":{"type":["string","null"]},
        "endedAt":{"type":["string","null"]},
        "modelCalls":{"type":["integer","null"]},
        "inputTokens":{"type":["integer","null"]},
        "cachedTokens":{"type":["integer","null"]},
        "outputTokens":{"type":["integer","null"]},
        "cost":{"type":["object","null"]},
        "refusedAnswers":{"type":["integer","null"]},
        "failureReason":{"type":["string","null"]},
        "contentState":{"enum":["KEPT","DELETED","HIDDEN"]}
        """;

    static final String ROW = schema("", "");
    static final String OPENED = schema("""
        ,"asked","did","answer","places","refused","failure","log","facts"
        """, """
        ,"asked":{"type":["object","null"]},
        "did":{"type":"array","items":{"type":"object"}},
        "answer":{},
        "places":{"type":"array","items":{"type":"object"}},
        "refused":{"type":"array","items":{"type":"object","additionalProperties":false,"required":["at","answer","reason"],
          "properties":{"at":{"type":"integer"},"answer":{},"reason":{"type":"string"}}}},
        "failure":{"type":["object","null"],"additionalProperties":false,"required":["reason","message","at"],"properties":{
          "reason":{"type":"string"},"message":{"type":"string"},"at":{"type":["string","null"]}}},
        "log":{"type":"array","items":{"type":"object"}},
        "facts":{"type":["object","null"]}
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
