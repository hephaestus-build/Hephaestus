package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A confirmed comment on work that the reader may see. */
public record LatestFeedbackPostDTO(
        @NonNull FeedbackLocation location,
        @NonNull UUID feedbackId,
        @NonNull Instant postedAt,
        @Nullable ItemRefDTO item) {}
