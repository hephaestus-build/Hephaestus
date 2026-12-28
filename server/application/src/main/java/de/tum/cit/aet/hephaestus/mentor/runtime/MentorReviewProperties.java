package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * When enabled, the team runner takes sealed team reviews.
 * The setting does not select a review's producer. An event left pending past its lifetime expires at intake.
 *
 * @param enabled whether the mentor writes the feedback on team reviews
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(boolean enabled) {}
