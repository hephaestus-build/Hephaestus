package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component
public class PracticeReviewHealthIndicator implements HealthIndicator {

    private final boolean reviewsEnabled;
    private final boolean gitEnabled;

    public PracticeReviewHealthIndicator(
            @Value("${" + RuntimeRole.AGENT_ENABLED_PROPERTY + ":false}") boolean reviewsEnabled,
            @Value("${hephaestus.git.enabled:false}") boolean gitEnabled) {
        this.reviewsEnabled = reviewsEnabled;
        this.gitEnabled = gitEnabled;
    }

    @Override
    public Health health() {
        if (!reviewsEnabled) {
            return Health.up().withDetail("reviewsEnabled", false).build();
        }
        if (!gitEnabled) {
            return Health.outOfService()
                    .withDetail("reviewsEnabled", true)
                    .withDetail("reason", "GIT_CHECKOUT_DISABLED")
                    .build();
        }
        return Health.up().withDetail("reviewsEnabled", true).build();
    }
}
