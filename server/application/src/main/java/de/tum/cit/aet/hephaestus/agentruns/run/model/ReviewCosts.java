package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What complete reviews cost, for an estimate of the next ones, as AI Models' ledger recorded their calls. */
public interface ReviewCosts {
    /**
     * The mean of what each of these reviews cost, over the reviews with a call. A call counts its upper bound while it
     * has no price; {@code null} when no review has a call, or when one call has neither a price nor an upper bound.
     */
    @Nullable
    BigDecimal meanReviewCost(long workspaceId, Collection<UUID> reviewIds);
}
