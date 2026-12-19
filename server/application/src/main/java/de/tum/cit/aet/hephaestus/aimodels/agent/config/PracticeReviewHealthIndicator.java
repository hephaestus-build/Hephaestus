package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.agentruns.job.AgentProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component
public class PracticeReviewHealthIndicator implements HealthIndicator {

    private final AgentProperties agentProperties;
    private final boolean gitEnabled;

    public PracticeReviewHealthIndicator(
            AgentProperties agentProperties, @Value("${hephaestus.git.enabled:false}") boolean gitEnabled) {
        this.agentProperties = agentProperties;
        this.gitEnabled = gitEnabled;
    }

    @Override
    public Health health() {
        if (!agentProperties.enabled()) {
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
