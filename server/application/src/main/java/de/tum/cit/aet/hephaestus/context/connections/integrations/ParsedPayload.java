package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** The text and read-only tree of a parsed delivery. Bind the handler's DTO from this tree. Never log either form. */
@NamedInterface(name = "integrations", propagate = false)
public interface ParsedPayload {
    String content();

    JsonNode payload();
}
