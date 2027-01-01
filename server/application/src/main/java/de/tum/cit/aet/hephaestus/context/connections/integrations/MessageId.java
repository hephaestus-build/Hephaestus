package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.modulith.NamedInterface;

/** The native ID of a message in its conversation. */
@NamedInterface(name = "integrations", propagate = false)
public record MessageId(@JsonValue String value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public MessageId {
        if (value.isBlank()) throw new IllegalArgumentException("Missing message ID");
    }
}
