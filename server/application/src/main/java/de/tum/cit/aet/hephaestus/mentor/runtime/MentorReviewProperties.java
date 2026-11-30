package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Whether the mentor takes up sealed reviews. Off by default. Only a seal that chose the mentor writes an event for it,
 * so a proof environment also opens the producer gate of {@code hephaestus.practice-review.feedback-producer}. It is
 * removed with the LEGACY producer (D1), after which the mentor's review handler is the only one.
 *
 * @param enabled whether the review pass runs
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(boolean enabled) {}
