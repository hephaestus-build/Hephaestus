package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Pricing and sharing are set separately. */
@Schema(description = "Create a model on an instance LLM connection")
public record CreateLlmModelRequestDTO(
        @Nullable
        @Size(max = 63)
        @Schema(description = "Optional internal slug; generated from displayName when omitted")
        String slug,

        @NonNull @NotBlank @Size(max = 128) @Schema(description = "Human-readable name")
        String displayName,

        @NonNull @NotBlank @Size(max = 256) @Schema(description = "Upstream provider model id")
        String upstreamModelId,

        @Nullable @Min(1) @Schema(description = "Context window in tokens")
        Integer contextWindow,

        @Nullable @Min(1) @Schema(description = "Maximum output tokens")
        Integer maxOutputTokens,

        @Nullable
        @Schema(description = "Reasoning effort to request; null sends none, so the provider's own default applies")
        ReasoningEffort reasoningEffort,

        @Nullable
        @Schema(description = "Who operates the systems the work is sent to; omit to leave the model undeclared")
        LlmDataOperator operatedBy,

        @Nullable @Size(max = 200) @Schema(description = "Admin-only note: region, agreement, renewal date")
        String dataHandlingNote,

        @Nullable @Schema(description = "Whether the model is active (default false)")
        Boolean enabled,

        @Nullable @Schema(description = "Model brand declared by an admin; display only")
        AiModelBrand brand,

        @Nullable
        @Min(1)
        @Max(LlmCatalogModel.MAX_IMAGE_TOKENS)
        @Schema(
                description =
                        "The most input tokens that the provider charges for one image; omit for a model that reads no images")
        Integer imageTokens)
        implements LlmModelSettings {}
