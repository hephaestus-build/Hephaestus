package de.tum.cit.aet.hephaestus.work.evidence.capture;

import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Captured source data for an account's conversation. */
public interface ContentSource {
    String OUTPUT_PREFIX = "inputs/context/";

    boolean supports(ConversationContextRequest request);

    default boolean required() {
        return true;
    }

    default boolean ownsPath(String path) {
        return path.startsWith(OUTPUT_PREFIX);
    }

    /**
     * The document at {@code path}, read on demand. It tells {@code sources} each source whose words the document holds,
     * so the turn binds them before the document leaves the server.
     */
    default Optional<JsonNode> read(
            long workspaceId, long accountId, String path, ConversationContextRequest.Sources sources) {
        return Optional.empty();
    }

    void contribute(ConversationContextRequest request, Map<String, byte[]> files);
}
