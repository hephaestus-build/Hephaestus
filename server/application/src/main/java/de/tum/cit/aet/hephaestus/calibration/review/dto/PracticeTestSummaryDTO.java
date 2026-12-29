package de.tum.cit.aet.hephaestus.calibration.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PracticeTestSummaryDTO(
        int version,
        ReviewStatus status,
        Instant createdAt,
        @Nullable String costUsd,
        @Nullable UUID ownTrialId) {}
