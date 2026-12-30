package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * A proof that checked the stored JSON. The handler binds its DTO from the same tree the proof checked.
 * Implementations must keep the original text and tree out of logs. Treat the tree as read-only.
 */
@NamedInterface(name = "provider", propagate = false)
public interface VerifiedJson extends Event.Connection {
    String content();

    JsonNode payload();
}
