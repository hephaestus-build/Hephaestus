package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Connect your own AI provider")
public record CreateWorkspaceLlmConnectionRequestDTO(
        @Nullable
        @Size(max = 63)
        @Schema(description = "Optional internal slug; generated from displayName when omitted")
        String slug,

        @NonNull @NotBlank @Size(max = 128) @Schema(description = "Human-readable name")
        String displayName,

        @NonNull @NotBlank @Size(max = 2048) @Schema(description = "Provider base URL")
        String baseUrl,

        @NonNull @NotNull @Schema(description = "Wire protocol", example = "openai-responses")
        LlmApiProtocol apiProtocol,

        @Nullable @Schema(description = "Credential shape (default BEARER)")
        LlmAuthMode authMode,

        @Nullable @Schema(description = "API key (write-only; never returned)")
        String apiKey,

        @Nullable @Schema(description = "Whether the connection is active (default false)")
        Boolean enabled,

        @Nullable @Schema(description = "Admin-declared connection platform; null when not declared")
        LlmConnectionPlatform connectionPlatform) {
    @Override
    public String toString() {
        return "CreateWorkspaceLlmConnectionRequestDTO[slug=" + slug + ", displayName=" + displayName + ", baseUrl="
                + baseUrl + ", apiProtocol=" + apiProtocol + ", authMode=" + authMode + ", apiKey=***, enabled="
                + enabled + ", connectionPlatform=" + connectionPlatform + "]";
    }
}
