package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rotation of the access token that each GitLab connection holds.
 *
 * @param thresholdDays Days before a GitLab connection token expires at which Hephaestus rotates it. Set 0 to only
 *     report the expiring token without rotating it.
 * @param validityDays Lifetime in days of the new token that a GitLab token rotation requests. Must be at least 1.
 */
@ConfigurationProperties(prefix = "hephaestus.integration.gitlab.access-token-rotation")
public record GitLabTokenRotationProperties(
        @DefaultValue("7") int thresholdDays,
        @DefaultValue("90") int validityDays) {
    public GitLabTokenRotationProperties {
        if (thresholdDays < 0) {
            throw new IllegalArgumentException("threshold-days must be >= 0, got: " + thresholdDays);
        }
        if (validityDays < 1) {
            throw new IllegalArgumentException("validity-days must be >= 1, got: " + validityDays);
        }
    }
}
