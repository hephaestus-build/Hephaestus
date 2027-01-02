package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A model on a workspace's own AI provider connection. Unlike the instance catalog, price is
 * inline on the model — no history — since a workspace's own spend has no separate temporal audit.
 */
@Schema(description = "A model on your AI provider")
public record WorkspaceLlmModelDTO(
        @NonNull @Schema(description = "Model id") Long id,

        @NonNull @Schema(description = "Owning connection id")
        Long connectionId,

        @NonNull @Schema(description = "Owning connection's display name")
        String connectionDisplayName,

        @NonNull @Schema(description = "Unique slug within the workspace")
        String slug,

        @NonNull @Schema(description = "Human-readable name")
        String displayName,

        @Nullable @Schema(description = "Model brand declared by an admin; display only")
        AiModelBrand brand,

        @NonNull @Schema(description = "Upstream provider model id")
        String upstreamModelId,

        @Nullable @Schema(description = "Probed forced_tool_choice capability; null until established")
        Boolean forcedToolChoice,

        @Nullable @Schema(description = "Context window an admin set; null leaves it to the provider's metadata")
        Integer contextWindow,

        @Nullable @Schema(description = "Maximum output tokens an admin set; null leaves it to the provider's metadata")
        Integer maxOutputTokens,

        @Nullable
        @Schema(
                description =
                        "The most input tokens that the provider charges for one image; null for a model that gets no images")
        Integer imageTokens,

        @NonNull @Schema(description = "Token limits the model runs with, each with its source")
        LlmModelLimitsDTO limits,

        @Nullable
        @Schema(
                description =
                        "Reasoning effort requested of the model; null sends none, the provider's default applies")
        ReasoningEffort reasoningEffort,

        @Nullable @Schema(description = "Who operates the systems the work is sent to; null until declared")
        LlmDataOperator operatedBy,

        @Nullable @Schema(description = "Admin-only note: region, agreement, renewal date")
        String dataHandlingNote,

        @NonNull @Schema(description = "Data-handling tier derived from the operator; UNDECLARED until it is set")
        DataHandlingTier dataHandlingTier,

        @NonNull @Schema(description = "Active toggle") Boolean enabled,

        @NonNull @Schema(description = "Whether the model can run now, or the first reason it cannot")
        LlmModelReadiness readiness,

        @NonNull @Schema(description = "Pricing mode") PricingMode pricingMode,

        @Nullable @Schema(description = "Input rate per 1M tokens (USD)")
        BigDecimal per1mInputUsd,

        @Nullable @Schema(description = "Output rate per 1M tokens (USD)")
        BigDecimal per1mOutputUsd,

        @Nullable @Schema(description = "Cache-read rate per 1M tokens (USD)")
        BigDecimal per1mCacheReadUsd,

        @Nullable @Schema(description = "Cache-write rate per 1M tokens (USD)")
        BigDecimal per1mCacheWriteUsd,

        @NonNull @Schema(description = "Currency code") String currency,
        @Nullable @Schema(description = "Price note") String priceNote,
        @NonNull @Schema(description = "Creation timestamp") Instant createdAt,

        @Nullable @Schema(description = "Last update timestamp")
        Instant updatedAt,

        @Nullable
        @Schema(
                description =
                        "The instance pool whose capacity the model's calls share; only an instance admin sets it")
        LlmCallPoolMembershipDTO callPool,

        @Nullable
        @Schema(
                description =
                        "Why the tool-choice test that this save ran did not finish; null when it finished or none ran")
        ToolChoiceTestError toolChoiceTestError) {
    public static WorkspaceLlmModelDTO from(
            WorkspaceLlmModel model,
            @Nullable LlmCallPool callPool,
            @Nullable ToolChoiceTestError toolChoiceTestError) {
        return new WorkspaceLlmModelDTO(
                model.getId(),
                model.getConnection().getId(),
                model.getConnection().getDisplayName(),
                model.getSlug(),
                model.getDisplayName(),
                model.getBrand(),
                model.getUpstreamModelId(),
                model.getForcedToolChoice(),
                model.getContextWindow(),
                model.getMaxOutputTokens(),
                model.getImageTokens(),
                LlmModelLimitsDTO.from(model.limits()),
                model.getReasoningEffort(),
                model.getDataHandling().getOperatedBy(),
                model.getDataHandling().getNote(),
                model.getDataHandlingTier(),
                model.isEnabled(),
                LlmModelReadiness.of(model, model.getConnection().isEnabled(), model.getPricingMode(), true),
                model.getPricingMode(),
                model.getPer1mInputUsd(),
                model.getPer1mOutputUsd(),
                model.getPer1mCacheReadUsd(),
                model.getPer1mCacheWriteUsd(),
                model.getCurrency(),
                model.getPriceNote(),
                model.getCreatedAt(),
                model.getUpdatedAt(),
                callPool == null ? null : LlmCallPoolMembershipDTO.from(callPool),
                toolChoiceTestError);
    }
}
