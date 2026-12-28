package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What reviews cost and which models they called, as AI Models' ledger recorded their calls. */
public interface ReviewCosts {
    /**
     * The mean of what each of these reviews cost, over the reviews with a call. A call counts its upper bound while it
     * has no price; {@code null} when no review has a call, or when one call has neither a price nor an upper bound.
     */
    @Nullable
    BigDecimal meanReviewCost(long workspaceId, Collection<UUID> reviewIds);

    /** The models that each review called, by provider name. A review without a call has no entry. */
    Map<UUID, String> reviewModels(long workspaceId, Set<UUID> reviewIds);
}
