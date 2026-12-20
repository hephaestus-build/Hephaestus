package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.math.BigDecimal;

/**
 * What a review's model calls cost, each open or unmeasured call at its upper bound.
 *
 * @param priced false while one call has neither a price nor a bound, so the review's cost is unknown
 */
public record ReviewSpend(BigDecimal cost, boolean priced) {}
