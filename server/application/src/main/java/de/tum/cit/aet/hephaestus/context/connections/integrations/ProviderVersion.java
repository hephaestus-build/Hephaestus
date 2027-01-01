package de.tum.cit.aet.hephaestus.context.connections.integrations;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import org.springframework.modulith.NamedInterface;

/** The revision from the provider, such as the head commit of a pull request. */
@NamedInterface(name = "integrations", propagate = false)
public record ProviderVersion(@JsonValue String value) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public ProviderVersion {
        if (value.isBlank()) throw new IllegalArgumentException("Missing provider version");
    }
}
