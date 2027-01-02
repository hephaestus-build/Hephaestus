package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// Price only verified, complete measurements; rates cannot verify usage or replace a frozen charge.
// Each row commits independently so one unpriceable row cannot roll back the pass.
@Component
public class LlmUsageRepricer {

    private static final Logger log = LoggerFactory.getLogger(LlmUsageRepricer.class);

    private final LlmUsageEventRepository usageRepository;
    private final LlmModelPriceRepository priceRepository;
    private final WorkspaceLlmModelRepository workspaceModelRepository;

    public LlmUsageRepricer(
            LlmUsageEventRepository usageRepository,
            LlmModelPriceRepository priceRepository,
            WorkspaceLlmModelRepository workspaceModelRepository) {
        this.usageRepository = usageRepository;
        this.workspaceModelRepository = workspaceModelRepository;
        this.priceRepository = priceRepository;
    }

    /** What happened to one row. */
    public enum ResultOutcome {
        /** A rate was found and applied; the row now counts toward its purse's total. */
        REPRICED,
        STILL_UNPRICEABLE,
        /** No price could be resolved from the stored catalog references. Nothing was written. */
        UNIDENTIFIABLE,
        /**
         * The row measured no billable token, so any rate, a free one included, would price spend nobody
         * observed. Nothing was written; the row stays unknown.
         */
        NO_TOKEN_EVIDENCE,
        /** Source selection did not accept this measurement. No price can repair that decision. */
        UNVERIFIED_MEASUREMENT,
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ResultOutcome reprice(UnpricedLedgerRow row) {
        if (row.measurementVerification() != MeasurementVerification.VERIFIED) {
            return ResultOutcome.UNVERIFIED_MEASUREMENT;
        }
        if (!row.hasTokenEvidence()) {
            return ResultOutcome.NO_TOKEN_EVIDENCE;
        }
        LlmPriceSnapshot price = new LlmPriceSnapshot(
                row.fundingSource(),
                row.initialPricingState(),
                row.appliedPriceId(),
                row.appliedWorkspaceModelId(),
                row.appliedPer1mInputUsd(),
                row.appliedPer1mOutputUsd(),
                row.appliedPer1mCacheReadUsd(),
                row.appliedPer1mCacheWriteUsd());
        if (price.pricingState() == UsagePricingState.UNPRICED || missesARateItNeeds(row, price)) {
            Rates rates = resolveRates(row);
            if (rates == null) return ResultOutcome.UNIDENTIFIABLE;
            LlmPriceSnapshot resolved = rates.toSnapshot(row.fundingSource());
            // A catalogue edit may fill a missing rate, but cannot replace a rate that this call froze.
            price = new LlmPriceSnapshot(
                    row.fundingSource(),
                    row.initialPricingState() == UsagePricingState.UNPRICED
                            ? resolved.pricingState()
                            : row.initialPricingState(),
                    row.initialPricingState() == UsagePricingState.UNPRICED
                            ? resolved.appliedPriceId()
                            : row.appliedPriceId() != null ? row.appliedPriceId() : resolved.appliedPriceId(),
                    row.appliedWorkspaceModelId() != null
                            ? row.appliedWorkspaceModelId()
                            : resolved.appliedWorkspaceModelId(),
                    row.appliedPer1mInputUsd() != null ? row.appliedPer1mInputUsd() : resolved.per1mInputUsd(),
                    row.appliedPer1mOutputUsd() != null ? row.appliedPer1mOutputUsd() : resolved.per1mOutputUsd(),
                    row.appliedPer1mCacheReadUsd() != null
                            ? row.appliedPer1mCacheReadUsd()
                            : resolved.per1mCacheReadUsd(),
                    row.appliedPer1mCacheWriteUsd() != null
                            ? row.appliedPer1mCacheWriteUsd()
                            : resolved.per1mCacheWriteUsd());
        }
        if (price.pricingState() == UsagePricingState.UNPRICED) {
            return ResultOutcome.STILL_UNPRICEABLE;
        }
        LlmPriceSnapshot.Cost computed = price.calculateCost(
                row.inputTokens(), row.outputTokens(), row.cacheReadTokens(), row.cacheWriteTokens());
        if (computed.usd() == null || missesARateItNeeds(row, price)) {
            // The catalogue row exists and claims to be priced, but not for every bucket this event
            // actually used. Charging the buckets it does cover would under-bill silently, which is the
            // one thing UNPRICED exists to prevent.
            return ResultOutcome.STILL_UNPRICEABLE;
        }
        int updated = usageRepository.applyResolvedPrice(row.id(), computed.usd(), price, row);
        if (updated == 0) {
            return ResultOutcome.STILL_UNPRICEABLE;
        }
        log.info(
                "Repriced ledger event {} ({} tokens in / {} out, model {}) as {} at {} USD",
                row.id(),
                row.inputTokens(),
                row.outputTokens(),
                row.model(),
                price.pricingState(),
                computed.usd());
        return ResultOutcome.REPRICED;
    }

    /**
     * A rate the resolved price is missing cannot be charged. Mirrors the same rule in
     * {@code LlmUsageRecorder}, deliberately duplicated rather than shared: this one is asked about a
     * stored row and that one about a call's usage, and collapsing them would mean one of the two callers
     * building a fake instance of the other's type to ask its question.
     */
    private static boolean missesARateItNeeds(UnpricedLedgerRow row, LlmPriceSnapshot price) {
        // NO_CHARGE has no rates by design and is a real zero, not a gap. No price has a rate for search units.
        return (price.pricingState() == UsagePricingState.PRICED
                && ((row.inputTokens() > 0 && price.per1mInputUsd() == null)
                        || (row.outputTokens() > 0 && price.per1mOutputUsd() == null)
                        || (row.cacheReadTokens() > 0 && price.per1mCacheReadUsd() == null)
                        || (row.cacheWriteTokens() > 0 && price.per1mCacheWriteUsd() == null)
                        || row.searchUnits() > 0));
    }

    private @Nullable Rates resolveRates(UnpricedLedgerRow row) {
        if (row.initialPricingState() == UsagePricingState.UNPRICED
                && row.fundingSource() == UsageFundingSource.INSTANCE) {
            var modelId = usageRepository.findAppliedInstanceModelId(row.id());
            if (modelId.isPresent())
                return priceRepository
                        .findByModelIdAndEffectiveToIsNull(modelId.get())
                        .map(Rates::of)
                        .orElse(null);
        }
        if (row.appliedPriceId() != null) {
            return priceRepository.findById(row.appliedPriceId()).map(Rates::of).orElse(null);
        }
        if (row.appliedWorkspaceModelId() != null) {
            if (row.workspaceId() == null) return null;
            return workspaceModelRepository
                    .findByIdAndWorkspaceId(row.appliedWorkspaceModelId(), row.workspaceId())
                    .map(Rates::of)
                    .orElse(null);
        }
        return null;
    }

    /** The four per-million rates and whether the catalogue considers the model priced at all. */
    private record Rates(
            PricingMode mode,
            @Nullable Long priceId,
            @Nullable Long workspaceModelId,
            @Nullable BigDecimal input,
            @Nullable BigDecimal output,
            @Nullable BigDecimal cacheRead,
            @Nullable BigDecimal cacheWrite) {
        static Rates of(LlmModelPrice price) {
            return new Rates(
                    price.getPricingMode(),
                    price.getId(),
                    null,
                    price.getPer1mInputUsd(),
                    price.getPer1mOutputUsd(),
                    price.getPer1mCacheReadUsd(),
                    price.getPer1mCacheWriteUsd());
        }

        static Rates of(WorkspaceLlmModel model) {
            return new Rates(
                    model.getPricingMode(),
                    null,
                    model.getId(),
                    model.getPer1mInputUsd(),
                    model.getPer1mOutputUsd(),
                    model.getPer1mCacheReadUsd(),
                    model.getPer1mCacheWriteUsd());
        }

        LlmPriceSnapshot toSnapshot(UsageFundingSource fundingSource) {
            UsagePricingState state = switch (mode) {
                case PRICED -> UsagePricingState.PRICED;
                case NO_CHARGE -> UsagePricingState.NO_CHARGE;
                case UNPRICED -> UsagePricingState.UNPRICED;
            };
            return new LlmPriceSnapshot(
                    fundingSource, state, priceId, workspaceModelId, input, output, cacheRead, cacheWrite);
        }
    }
}
