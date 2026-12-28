package de.tum.cit.aet.hephaestus.reviews.spi;

import com.fasterxml.jackson.annotation.JsonValue;

public enum OmissionReason {
    SELECTION("selection"),
    TRUNCATED("truncated"),
    NO_ACCESS("no-access"),
    UNAVAILABLE("unavailable"),
    BUDGET("budget"),
    DEADLINE("deadline"),
    TOO_LARGE("too-large"),
    OFF_FORMAT("off-format"),
    REFUSED("refused"),
    ERROR("error"),
    UNCHECKED_ANSWER("unchecked-answer"),
    CANCELLED("cancelled");

    private final String wireValue;

    OmissionReason(String wireValue) {
        this.wireValue = wireValue;
    }

    @JsonValue
    public String wireValue() {
        return wireValue;
    }
}
