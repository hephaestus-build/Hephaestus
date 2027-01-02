package de.tum.cit.aet.hephaestus.ai.models;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What the runtime can send. Protocol names identify wire shapes, not vendors; {@link #wire()} is the persisted and API form. */
@NamedInterface(name = "catalog", propagate = false)
public enum LlmApiProtocol {
    OPENAI_COMPLETIONS("openai-completions", "/chat/completions");

    private final String wire;
    private final String upstreamPath;

    LlmApiProtocol(String wire, String upstreamPath) {
        this.wire = wire;
        this.upstreamPath = upstreamPath;
    }

    @JsonValue
    public String wire() {
        return wire;
    }

    /** The path appended to the connection's base URL for one call. */
    public String upstreamPath() {
        return upstreamPath;
    }

    public static Optional<LlmApiProtocol> parse(@Nullable String wire) {
        return Arrays.stream(values())
                .filter(protocol -> protocol.wire.equals(wire))
                .findFirst();
    }
}
