package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * Partial update of a model's metadata. Every field is optional; an absent (null) field keeps
 * its current value. Pricing and sharing are updated through their own endpoints, not here.
 *
 * <p>Data handling is the exception: the operator and the note are replaced wholesale on every
 * update, so omitting the operator declares the model undeclared again.
 */
@Schema(description = "Update a model's metadata (all fields optional; pricing and sharing are separate)")
public record UpdateLlmModelRequestDTO(
        @Nullable @Size(max = 128) @Schema(description = "Human-readable name")
        String displayName,

        @Nullable @Min(1) @Schema(description = "Context window in tokens")
        Integer contextWindow,

        @Nullable @Min(1) @Schema(description = "Maximum output tokens")
        Integer maxOutputTokens,

        @Nullable
        @Schema(description = "Reasoning effort to request; null keeps the current one (see clearReasoningEffort)")
        ReasoningEffort reasoningEffort,

        @Nullable @Schema(description = "True clears the reasoning effort, so the provider's own default applies")
        Boolean clearReasoningEffort,

        @Nullable
        @Schema(description = "Who operates the systems the work is sent to; omit to leave the declaration unchanged")
        LlmDataOperator operatedBy,

        @Nullable @Size(max = 200) @Schema(description = "Admin-only note: region, agreement, renewal date")
        String dataHandlingNote,

        @Nullable @Schema(description = "Active toggle (off = existing settings stop working)")
        Boolean enabled,

        @Nullable @Schema(description = "Model brand declared by an admin; null keeps current")
        AiModelBrand brand,

        @Nullable @Schema(description = "Clear the declared model brand")
        Boolean clearBrand,

        @Nullable @Schema(description = "Clear the data-handling declaration, so the model is undeclared")
        Boolean clearDataHandling,

        @Nullable @Schema(description = "True clears the admin's context window, so the provider's value applies")
        Boolean clearContextWindow,

        @Nullable @Schema(description = "True clears the admin's maximum output, so the provider's value applies")
        Boolean clearMaxOutputTokens,

        @Nullable
        @Min(1)
        @Max(LlmCatalogModel.MAX_IMAGE_TOKENS)
        @Schema(description = "The most input tokens that the provider charges for one image")
        Integer imageTokens,

        @Nullable @Schema(description = "True clears the image tokens, so the model gets no images")
        Boolean clearImageTokens) {
    /** The settings part of this request, which both catalogs apply the same way. */
    LlmModelSettingsChange settingsChange() {
        return new LlmModelSettingsChange(
                displayName,
                contextWindow,
                clearContextWindow,
                maxOutputTokens,
                clearMaxOutputTokens,
                imageTokens,
                clearImageTokens,
                reasoningEffort,
                clearReasoningEffort,
                brand,
                clearBrand,
                operatedBy,
                dataHandlingNote,
                clearDataHandling,
                enabled);
    }
}
