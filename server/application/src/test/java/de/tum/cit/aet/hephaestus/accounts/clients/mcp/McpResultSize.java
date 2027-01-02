package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import java.nio.charset.StandardCharsets;
import tools.jackson.databind.json.JsonMapper;

/**
 * The size budget of one list tool call (ADR 0110, Update 2026-11-30). A client cuts or refuses a tool output past
 * its own limit, so a full page must fit with room to spare.
 */
public final class McpResultSize {

    /** A full page of a list tool, as JSON. */
    public static final int BUDGET_BYTES = 16 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private McpResultSize() {}

    /** The bytes that a client receives for this structured content. */
    public static int bytes(Object structuredContent) {
        return JSON.writeValueAsString(structuredContent).getBytes(StandardCharsets.UTF_8).length;
    }
}
