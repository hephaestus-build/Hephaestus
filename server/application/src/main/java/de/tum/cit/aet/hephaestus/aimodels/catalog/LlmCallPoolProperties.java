package de.tum.cit.aet.hephaestus.aimodels.catalog;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * @param maxCooldown Longest shared provider pause accepted from an instance-funded HTTP 429 response.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.llm.call-pools")
public record LlmCallPoolProperties(
        @DefaultValue("PT5M")
        @NotNull
        @DurationMin(
                seconds = 1,
                message = "hephaestus.llm.call-pools.max-cooldown (HEPHAESTUS_LLM_CALL_POOLS_MAX_COOLDOWN) must be"
                        + " at least 1 second")
        Duration maxCooldown) {}
