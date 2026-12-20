package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the ledger holds of one attempt's model calls for a review.
 *
 * @param sourceId the job that made the calls; its ledger rows can outlive it
 * @param costUsd the cost with each open or unmeasured call at its upper bound; {@code null} while one call has neither
 *     a price nor a bound
 * @param includesUpperBound whether a bound stands in for a cost that nobody measured
 */
public record ReviewCallUsage(
        UUID reviewId,
        UUID sourceId,
        int sourceAttempt,
        long calls,
        long inputTokens,
        long outputTokens,
        long reasoningTokens,
        long cacheReadTokens,
        long cacheWriteTokens,
        @Nullable BigDecimal costUsd,
        UsagePricingState pricingState,
        boolean includesUpperBound) {}
