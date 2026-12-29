package de.tum.cit.aet.hephaestus.reviews.spi;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "ReviewFeedbackWriting")
public enum FeedbackWriting {
    WRITTEN,
    NOTHING_TO_SAY,
    FAILED
}
