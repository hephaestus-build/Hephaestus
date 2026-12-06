package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

/**
 * What a finished trial's model calls cost, summed from its usage ledger rows. An open or unmeasured call counts at its
 * price bound.
 *
 * @param currency the ISO 4217 code of {@code amount}
 * @param includesUpperBound whether {@code amount} counts a call at its price bound, so the trial cost at most that
 */
public record TrialCostDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal amount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String currency,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean includesUpperBound) {}
