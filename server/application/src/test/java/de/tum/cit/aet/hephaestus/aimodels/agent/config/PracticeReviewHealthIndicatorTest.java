package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.job.AgentProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

class PracticeReviewHealthIndicatorTest extends BaseUnitTest {

    @Test
    void shouldRefuseReadinessWhenReviewsHaveNoCheckout() {
        var health = indicator(true, false).health();

        assertThat(health.getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
        assertThat(health.getDetails()).containsEntry("reason", "GIT_CHECKOUT_DISABLED");
    }

    @Test
    void shouldStayHealthyWhenReviewsAreDisabled() {
        assertThat(indicator(false, false).health().getStatus()).isEqualTo(Status.UP);
    }

    private static PracticeReviewHealthIndicator indicator(boolean agentEnabled, boolean gitEnabled) {
        return new PracticeReviewHealthIndicator(agent(agentEnabled), gitEnabled);
    }

    private static AgentProperties agent(boolean enabled) {
        return new AgentProperties(enabled, Duration.ZERO, Duration.ofDays(14), Duration.ofDays(90));
    }
}
