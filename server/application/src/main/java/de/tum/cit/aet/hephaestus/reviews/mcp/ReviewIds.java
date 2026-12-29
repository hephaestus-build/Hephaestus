package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The id arguments of the review tools. */
final class ReviewIds {
    private ReviewIds() {}

    static UUID of(Map<String, Object> arguments, String name) {
        try {
            return UUID.fromString(McpTools.requiredString(arguments, name));
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The argument " + name + " is not an id.", malformed);
        }
    }
}
