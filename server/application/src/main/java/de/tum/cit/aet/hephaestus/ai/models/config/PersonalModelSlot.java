package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.ModelLimits;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * One assigned tier as admission reads it: {@code declared} is the model's current operator tier, {@code enabled}
 * covers the model and its connection, and {@code priceId} is its current price row, {@code null} when it has none.
 */
public record PersonalModelSlot(
        DataHandlingTier tier,
        long modelId,
        long connectionId,
        DataHandlingTier declared,
        boolean enabled,
        @Nullable Long priceId,
        boolean billsEveryRate,
        ModelLimits limits) {
    /** The model as the catalog has it now, as a slot of {@code tier}. */
    public static PersonalModelSlot of(DataHandlingTier tier, LlmModel model, @Nullable LlmModelPrice price) {
        return new PersonalModelSlot(
                tier,
                Objects.requireNonNull(model.getId()),
                Objects.requireNonNull(model.getConnection().getId()),
                model.getDataHandlingTier(),
                model.getVisibility() == ModelVisibility.PUBLIC
                        && model.isEnabled()
                        && model.getConnection().isEnabled(),
                price == null ? null : price.getId(),
                PersonalModelSlot.billsEveryRate(price),
                model.limits());
    }

    /**
     * Whether a price bounds every token kind that a call can bill. A missing cache rate would price those tokens at
     * zero, so a priced model needs all four rates. A model with no metered cost needs none.
     */
    public static boolean billsEveryRate(@Nullable LlmModelPrice price) {
        if (price == null) return false;
        return switch (price.getPricingMode()) {
            case NO_CHARGE -> true;
            case PRICED ->
                Stream.of(
                                price.getPer1mInputUsd(),
                                price.getPer1mOutputUsd(),
                                price.getPer1mCacheReadUsd(),
                                price.getPer1mCacheWriteUsd())
                        .allMatch(Objects::nonNull);
            case UNPRICED -> false;
        };
    }

    /** Why the model itself cannot answer, apart from its tier; {@code null} when it can. */
    public @Nullable PersonalModelProblem problem() {
        if (!enabled()) return PersonalModelProblem.DISABLED;
        if (priceId() == null || !billsEveryRate()) return PersonalModelProblem.PRICE_INCOMPLETE;
        Integer context = limits().contextWindow();
        Integer output = limits().maxOutputTokens();
        return context != null && context > 0 && output != null && output > 0
                ? null
                : PersonalModelProblem.LIMITS_UNKNOWN;
    }
}
