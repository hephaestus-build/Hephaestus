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
 * @param practiceModelCalls  The model calls that one practice gets in a review.
 * @param practiceOutputTokens The output tokens that one practice gets in a review.
 * @param practiceInputTokens The input tokens that one practice gets in a review: what its model calls read anew,
 *                            uncached prompt and cache writes, without cache reads. It guards against a practice that
 *                            keeps rereading, not normal work.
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
        @Min(10000) @DefaultValue("342000") int practiceInputTokens,
        @DurationMin(minutes = 1) @DefaultValue("PT10M") Duration compositionTimeout) {
    /**
     * How many times the loop's own budget of a practice its review calls may take before the gateway refuses them. For
     * a compaction, the runner counts only the input tokens. The gateway also counts the call and its output tokens,
     * and it counts calls that open but do not reach the provider.
     */
    public static final int WORK_MARGIN = 2;

    private static final Duration COMPOSITION_CLOSE_WINDOW = Duration.ofMinutes(1);

    public Instant compositionRunDeadline(Instant leasedAt) {
        return leasedAt.plus(compositionTimeout).plus(COMPOSITION_CLOSE_WINDOW);
    }

    /** The work deadline shared by the model, composer and provider readback, before the driver's abort. */
    public static Instant compositionWorkDeadline(Instant runDeadline) {
        return runDeadline.minus(COMPOSITION_CLOSE_WINDOW);
    }
}
