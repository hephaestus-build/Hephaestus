package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Instance LLM connection projection. The stored API key is never serialized: {@code hasApiKey}
 * reports whether one is set and {@code apiKeyLast4} exposes only its final four characters for
 * recognition.
 */
@Schema(description = "Instance LLM provider connection (API key redacted)")
public record LlmConnectionDTO(
        @NonNull @Schema(description = "Connection ID") Long id,

        @NonNull @Schema(description = "Unique slug", example = "openai-prod")
        String slug,

        @NonNull @Schema(description = "Human-readable name")
        String displayName,

        @Nullable @Schema(description = "Admin-declared connection platform")
        LlmConnectionPlatform connectionPlatform,

        @NonNull @Schema(description = "Provider base URL") String baseUrl,

        @NonNull @Schema(description = "Wire protocol", example = "openai-responses")
        LlmApiProtocol apiProtocol,

        @NonNull @Schema(description = "The purposes a model on this connection can serve, from its protocol")
        List<ModelPurpose> purposes,

        @NonNull @Schema(description = "Credential shape") LlmAuthMode authMode,

        @NonNull @Schema(description = "Whether an API key is stored")
        Boolean hasApiKey,

        @Nullable @Schema(description = "Last four characters of the stored API key, if any")
        String apiKeyLast4,

        @NonNull @Schema(description = "Whether the connection is enabled")
        Boolean enabled,

        @Nullable
        @Schema(description = "When the provider first refused the stored API key; absent while no refusal is known")
        Instant keyRefusedAt,

        @NonNull @Schema(description = "Creation timestamp") Instant createdAt,

        @Nullable @Schema(description = "Last update timestamp")
        Instant updatedAt) {
    public static LlmConnectionDTO from(LlmConnection connection, SystemSecrets secrets) {
        String apiKey = connection.apiKey(secrets);
        boolean hasKey = apiKey != null && !apiKey.isBlank();
        String last4 = apiKey != null && hasKey && apiKey.length() >= 4 ? apiKey.substring(apiKey.length() - 4) : null;
        return new LlmConnectionDTO(
                connection.getId(),
                connection.getSlug(),
                connection.getDisplayName(),
                connection.getConnectionPlatform(),
                connection.getBaseUrl(),
                connection.getApiProtocol(),
                ModelPurpose.servedBy(connection.getApiProtocol()),
                connection.getAuthMode(),
                hasKey,
                last4,
                connection.isEnabled(),
                connection.getKeyRefusedAt(),
                connection.getCreatedAt(),
                connection.getUpdatedAt());
    }
}
