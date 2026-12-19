package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Deliberately narrow: a workspace admin gets display names and price framing, never an upstream model
 * id, base URL, or auth material.
 */
@Schema(description = "A model available for this workspace to bind a Task to")
public record AvailableLlmModelDTO(
        @NonNull @Schema(description = "SHARED (instance catalog) or WORKSPACE (your own provider)")
        LlmModelScope scope,

        @NonNull @Schema(description = "Model id, unique within its scope")
        Long id,

        @NonNull @Schema(description = "Human-readable name")
        String displayName,

        @Nullable @Schema(description = "Model brand declared by an admin; display only")
        AiModelBrand brand,

        @NonNull @Schema(description = "Owning connection's display name")
        String connectionDisplayName,

        @Nullable
        @Schema(
                description =
                        "Reasoning effort requested of the model; null sends none, the provider's default applies")
        ReasoningEffort reasoningEffort,

        @NonNull @Schema(description = "Data-handling tier derived from the admin's declared facts")
        DataHandlingTier dataHandlingTier,

        @NonNull
        @Schema(description = "The model purposes this model can be assigned to, from its connection's protocol")
        List<ModelPurpose> purposes,

        @NonNull @Schema(description = "Pricing mode") PricingMode pricingMode,

        @Nullable @Schema(description = "Input rate per 1M tokens (USD)")
        BigDecimal per1mInputUsd,

        @Nullable @Schema(description = "Output rate per 1M tokens (USD)")
        BigDecimal per1mOutputUsd,

        @Nullable @Schema(description = "Cache-read rate per 1M tokens (USD)")
        BigDecimal per1mCacheReadUsd,

        @Nullable @Schema(description = "Cache-write rate per 1M tokens (USD)")
        BigDecimal per1mCacheWriteUsd) {
    public static AvailableLlmModelDTO fromInstance(LlmModel model, @Nullable LlmModelPrice currentPrice) {
        PricingMode pricingMode = currentPrice != null ? currentPrice.getPricingMode() : PricingMode.UNPRICED;
        return new AvailableLlmModelDTO(
                LlmModelScope.SHARED,
                model.getId(),
                model.getDisplayName(),
                model.getBrand(),
                model.getConnection().getDisplayName(),
                model.getReasoningEffort(),
                model.getDataHandlingTier(),
                ModelPurpose.servedBy(model.getConnection().getApiProtocol()),
                pricingMode,
                currentPrice != null ? currentPrice.getPer1mInputUsd() : null,
                currentPrice != null ? currentPrice.getPer1mOutputUsd() : null,
                currentPrice != null ? currentPrice.getPer1mCacheReadUsd() : null,
                currentPrice != null ? currentPrice.getPer1mCacheWriteUsd() : null);
    }

    public static AvailableLlmModelDTO fromWorkspace(WorkspaceLlmModel model) {
        return new AvailableLlmModelDTO(
                LlmModelScope.WORKSPACE,
                model.getId(),
                model.getDisplayName(),
                model.getBrand(),
                model.getConnection().getDisplayName(),
                model.getReasoningEffort(),
                model.getDataHandlingTier(),
                ModelPurpose.servedBy(model.getConnection().getApiProtocol()),
                model.getPricingMode(),
                model.getPer1mInputUsd(),
                model.getPer1mOutputUsd(),
                model.getPer1mCacheReadUsd(),
                model.getPer1mCacheWriteUsd());
    }
}
