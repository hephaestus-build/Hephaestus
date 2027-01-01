package de.tum.cit.aet.hephaestus.context.evidence;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;
import java.util.regex.Pattern;

public record SourceContractVersion(String value) {
    private static final Pattern FORMAT = Pattern.compile("(?:0|[1-9]\\d*)\\.(?:0|[1-9]\\d*)\\.(?:0|[1-9]\\d*)");

    public static final String VERSION = "3.5.0";
    public static final SourceContractVersion CURRENT = new SourceContractVersion(VERSION);

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public SourceContractVersion {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid source contract version: " + value);
        }
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
