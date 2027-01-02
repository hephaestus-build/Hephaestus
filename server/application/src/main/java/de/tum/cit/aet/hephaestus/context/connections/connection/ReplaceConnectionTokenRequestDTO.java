package de.tum.cit.aet.hephaestus.context.connections.connection;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

@Schema(description = "A new token for a connection that you connected with a token")
public record ReplaceConnectionTokenRequestDTO(
        @Schema(
                description = "A token of the same provider that reaches the work of this connection",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "example-token")
        @NonNull
        @NotBlank(message = "Enter a token.")
        @Size(min = 1, max = 512, message = "A token has 1 to 512 characters.")
        String token) {
    @Override
    public String toString() {
        return "ReplaceConnectionTokenRequestDTO[token=***]";
    }
}
