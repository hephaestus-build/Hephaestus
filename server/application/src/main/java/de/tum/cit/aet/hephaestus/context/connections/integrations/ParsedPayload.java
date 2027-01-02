package de.tum.cit.aet.hephaestus.context.connections.integrations;

import tools.jackson.databind.JsonNode;

/** The text and read-only tree of a parsed delivery. Bind the handler's DTO from this tree. Never log either form. */
public interface ParsedPayload {
    String content();

    JsonNode payload();
}
