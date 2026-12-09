package de.tum.cit.aet.hephaestus.practices.feedback.dto;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A flag shared with the staff caller, with the feedback id only for a public work copy. */
public record FeedbackFlagDTO(
        @Nullable UUID feedbackId,
        @NonNull FeedbackDestination destination,
        @Nullable String note,
        @NonNull Instant flaggedAt) {}
