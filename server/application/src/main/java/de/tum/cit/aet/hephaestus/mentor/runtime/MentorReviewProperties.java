package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Whether the mentor takes up sealed reviews. Off by default. It never chooses a review's producer: only a seal that
 * chose the mentor writes an event for it. A project team's review does so when its workspace has the team mentor on.
 * An individual's review does so only with the producer gate of {@code hephaestus.practice-review.feedback-producer}
 * open too, so this switch alone changes no individual's review. While it is off, an event waits, and a pass that starts
 * more than {@code MentorReviewIntakePass.LIFETIME} after the seal records it {@code EXPIRED}.
 *
 * @param enabled whether the mentor takes up the sealed reviews that chose it
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(boolean enabled) {}
