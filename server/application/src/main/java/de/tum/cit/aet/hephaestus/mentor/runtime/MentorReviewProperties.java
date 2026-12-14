package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Whether the mentor takes up sealed reviews. On by default: every workspace's sealed reviews go to the mentor (ADR
 * 0160, amendment of 2026-12-14). An operator turns it off to pause the mentor. A paused mentor leaves each sealed
 * review's reference in its inbox, and the next pass takes it up; a handoff that expires meanwhile records silence for
 * the fix on the work.
 *
 * @param enabled whether the review pass runs
 */
@ConfigurationProperties(prefix = "hephaestus.mentor.review")
public record MentorReviewProperties(@DefaultValue("true") boolean enabled) {}
