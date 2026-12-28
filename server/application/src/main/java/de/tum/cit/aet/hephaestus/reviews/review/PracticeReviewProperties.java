package de.tum.cit.aet.hephaestus.reviews.review;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.time.Instant;
import org.hibernate.validator.constraints.time.DurationMin;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.modulith.NamedInterface;
import org.springframework.validation.annotation.Validated;

/**
 * Type-safe configuration properties for practice-aware PR review.
 *
 * <p>Binds to the {@code hephaestus.practice-review} prefix in application configuration.
 *
 * @param maxRequestsPerRequesterPerHour
 *                            manual review requests per person, workspace and hour. 0 disables the limit.
 * @param samplingTemperature requested model sampling temperature, or null for the provider default.
 * @param practiceModelCalls  The model calls that each practice of a scan may use, and those of one composition.
 * @param practiceOutputTokens The output tokens of a practice that the pinned method of a review records. No call is
 *                            refused for them.
 * @param compositionTimeout  the longest a review's composition run composes its feedback after the review is
 *                            measured. A destination still open then is withheld as not composed.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.practice-review")
@NamedInterface(name = "review", propagate = false)
public record PracticeReviewProperties(
        @Min(0) @DefaultValue("5") int maxRequestsPerRequesterPerHour,
        @Nullable @DecimalMin("0.0") @DecimalMax("2.0") Double samplingTemperature,
        @Min(1) @DefaultValue("36") int practiceModelCalls,
        @Min(1000) @DefaultValue("48000") int practiceOutputTokens,
        @DurationMin(minutes = 1) @DefaultValue("PT10M") Duration compositionTimeout) {
    private static final Duration COMPOSITION_CLOSE_WINDOW = Duration.ofMinutes(1);

    public Instant compositionRunDeadline(Instant leasedAt) {
        return leasedAt.plus(compositionTimeout).plus(COMPOSITION_CLOSE_WINDOW);
    }

    /** The work deadline shared by the model, composer and provider readback, before the driver's abort. */
    public static Instant compositionWorkDeadline(Instant runDeadline) {
        return runDeadline.minus(COMPOSITION_CLOSE_WINDOW);
    }
}
