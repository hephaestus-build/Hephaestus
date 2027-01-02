package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.modulith.NamedInterface;

/** The ID of one verified delivery in the inbox. */
@NamedInterface(name = "integrations", propagate = false)
public record DeliveryId(@JsonValue String value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public DeliveryId {
        if (value.isBlank()) throw new IllegalArgumentException("Missing delivery ID");
    }
}
