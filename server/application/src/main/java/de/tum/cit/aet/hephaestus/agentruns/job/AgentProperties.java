package de.tum.cit.aet.hephaestus.agentruns.job;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration for agent jobs: the {@code review_job} rows of practice reviews, which review sandboxes run.
 *
 * @param enabled           Turns on agent jobs, which run practice reviews, on this server.
 * @param drainTimeout      How long shutdown waits for leased review runs, with the gateway still available.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.agent")
public record AgentProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("PT30M") @NotNull Duration drainTimeout) {
    /** Bean Validation has no duration-comparison constraint, so the {@link Duration} bounds are checked here. */
    public AgentProperties {
        if (drainTimeout == null || drainTimeout.isNegative()) {
            throw new IllegalArgumentException("hephaestus.agent.drain-timeout must not be negative");
        }
    }
}
