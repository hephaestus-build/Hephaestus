package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.LlmConnectionPlatform;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * Partial update of your own AI provider connection. Every field is optional; an absent (null)
 * field keeps its current value. The API key is write-only: an absent {@code apiKey} keeps the stored
 * key, and {@code clearApiKey=true} removes it (clearing wins over a supplied value).
 */
@Schema(description = "Update your AI provider connection (all fields optional)")
public record UpdateWorkspaceLlmConnectionRequestDTO(
        @Nullable @Size(max = 128) @Schema(description = "Human-readable name")
        String displayName,

        @Nullable @Schema(description = "New API key (write-only; never returned)")
        String apiKey,

        @Nullable @Schema(description = "Set true to clear the stored API key")
        Boolean clearApiKey,

        @Nullable @Schema(description = "Whether the connection is active")
        Boolean enabled,

        @Nullable @Schema(description = "Admin-declared connection platform")
        LlmConnectionPlatform connectionPlatform,

        @Nullable @Schema(description = "Set true to clear the declared connection platform")
        Boolean clearConnectionPlatform) {
    /** Whether the update sets or clears the key, after which the connection's models are tested again. */
    public boolean replacesApiKey() {
        return apiKey != null || Boolean.TRUE.equals(clearApiKey);
    }

    @Override
    public String toString() {
        return "UpdateWorkspaceLlmConnectionRequestDTO[displayName=" + displayName + ", apiKey=***, clearApiKey="
                + clearApiKey + ", enabled=" + enabled + ", connectionPlatform=" + connectionPlatform
                + ", clearConnectionPlatform=" + clearConnectionPlatform + "]";
    }
}
