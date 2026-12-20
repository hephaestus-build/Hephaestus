package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Whether the mentor takes up sealed reviews. On by default: {@code application.yml} sets it, so the feedback of every
 * person's and every project team's review comes from the mentor (ADR 0160, amendment of 2026-12-14). It never chooses
 * a review's producer: only a seal that chose the mentor writes an event for it. An operator turns it off to pause the
 * mentor. While it is off, an event waits, and a pass that starts more than {@code MentorReviewIntakePass.LIFETIME}
 * after the seal records it {@code EXPIRED}. The mentor writes nothing for that review, and no other producer does.
 *
 * @param enabled whether the mentor takes up the sealed reviews that chose it
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(boolean enabled) {}
