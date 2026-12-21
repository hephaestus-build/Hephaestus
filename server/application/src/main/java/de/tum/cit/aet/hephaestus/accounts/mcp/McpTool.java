package de.tum.cit.aet.hephaestus.accounts.mcp;

import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One tool of the workspace MCP endpoint. It runs on the request thread, under the request's workspace
 * context and authentication, so the method security of the HTTP handler it stands for applies to it.
 */
public interface McpTool {

    /** The tool's name, description and input and output schemas. */
    McpSchema.Tool definition();

    /**
     * Whether a call needs {@code practices:write} (ADR 0110 decision 14): the tool changes the workspace, or it returns
     * what only that scope may read ({@link McpToolFor#needsWriteScope}).
     */
    default boolean writes() {
        return false;
    }

    /** Runs the tool. The arguments have passed the input schema. */
    McpSchema.CallToolResult call(Map<String, Object> arguments);

    /**
     * A stored reason goes out only when it is code-shaped, otherwise as UNKNOWN, never as text that a developer or a
     * provider wrote (ADR 0110 § Data contract).
     */
    static @Nullable String code(@Nullable String stored) {
        if (stored == null) {
            return null;
        }
        return stored.matches("[A-Z][A-Z0-9_]{0,63}") ? stored : "UNKNOWN";
    }

    static @Nullable String time(@Nullable Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
