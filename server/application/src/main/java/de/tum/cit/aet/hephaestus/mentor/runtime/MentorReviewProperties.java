package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Whether the mentor takes up sealed reviews. On by default: every workspace's sealed reviews go to the mentor (ADR
 * 0160, amendment of 2026-12-14). An operator turns it off to pause the mentor. A paused mentor leaves each sealed
 * review's reference in its inbox, and the next pass takes it up while the review's mentor work lives
 * ({@code MentorReviewIntakePass.LIFETIME} after the seal). A later pass records the event {@code EXPIRED}, and the
 * mentor writes nothing for that review.
 *
 * @param enabled whether the review pass runs
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(@DefaultValue("true") boolean enabled) {}
