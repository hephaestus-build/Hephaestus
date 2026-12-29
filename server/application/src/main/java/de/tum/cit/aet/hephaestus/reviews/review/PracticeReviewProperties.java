package de.tum.cit.aet.hephaestus.reviews.review;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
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
 * @param practiceModelCalls  The model calls that each practice of a scan may use.
 * @param practiceOutputTokens The output tokens of a practice that the pinned method of a review records. No call is
 *                            refused for them.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.practice-review")
@NamedInterface(name = "review", propagate = false)
public record PracticeReviewProperties(
        @Min(0) @DefaultValue("5") int maxRequestsPerRequesterPerHour,
        @Nullable @DecimalMin("0.0") @DecimalMax("2.0") Double samplingTemperature,
        @Min(1) @DefaultValue("36") int practiceModelCalls,
        @Min(1000) @DefaultValue("48000") int practiceOutputTokens) {}
