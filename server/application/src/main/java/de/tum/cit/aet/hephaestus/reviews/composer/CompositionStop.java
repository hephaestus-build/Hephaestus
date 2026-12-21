package de.tum.cit.aet.hephaestus.reviews.composer;

import org.springframework.modulith.NamedInterface;

/** Why a review with staged results must seal without another model call. */
@NamedInterface(name = "spi", propagate = false)
public enum CompositionStop {
    NO_AI,
    BUDGET,
    MODEL_UNAVAILABLE,
    RETRIES_EXHAUSTED
}
