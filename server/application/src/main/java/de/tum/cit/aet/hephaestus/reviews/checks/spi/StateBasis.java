package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record StateBasis(String explanation, @Nullable SearchWarrant search) implements ClaimBasis {
    public StateBasis(String explanation) {
        this(explanation, null);
    }
}
