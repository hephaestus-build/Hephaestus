package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Renewal and cancellation bounds. Admission reclaims permits whose owner has not renewed within the lease.
 *
 * @param permitLease Permit renewal window. A live server cancels calls after three quarters of this window
 *                    without renewal, and stops renewing a call past its deadline. Admission and administration reclaim expired grants. Provider debits remain charged after closure or expiry.
 * @param maxCooldown Longest shared provider pause accepted from an instance-funded HTTP 429 response.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.llm.call-pools")
public record LlmCallPoolProperties(
        @DefaultValue("PT1M")
        @NotNull
        @DurationMin(
                seconds = 20,
                message = "hephaestus.llm.call-pools.permit-lease (HEPHAESTUS_LLM_CALL_POOLS_PERMIT_LEASE) must be"
                        + " at least 20 seconds")
        Duration permitLease,

        @DefaultValue("PT5M")
        @NotNull
        @DurationMin(
                seconds = 1,
                message = "hephaestus.llm.call-pools.max-cooldown (HEPHAESTUS_LLM_CALL_POOLS_MAX_COOLDOWN) must be"
                        + " at least 1 second")
        Duration maxCooldown) {

    /** How often a server renews its permits. */
    public Duration renewEvery() {
        return permitLease.dividedBy(4);
    }

    /** How long a server holds its calls without a successful renewal before it cancels them. */
    public Duration selfFenceAfter() {
        return permitLease.minus(renewEvery());
    }
}
