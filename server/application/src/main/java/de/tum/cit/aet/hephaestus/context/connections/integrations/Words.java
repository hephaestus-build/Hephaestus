package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.springframework.modulith.NamedInterface;

/** What a tool calls one thing and more than one of it, in the middle of a sentence. */
@NamedInterface(name = "integrations", propagate = false)
public record Words(String one, String many) {
    public Words {
        if (one.isBlank() || many.isBlank()) throw new IllegalArgumentException("A name needs both word forms");
    }
}
