package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Schema(description = "The editor's proof that it created the pairing request")
public record RedeemHostPairingRequestDTO(
        @Schema(
                description = "The code verifier that the host used for the S256 challenge (RFC 7636)",
                implementation = String.class,
                minLength = 43,
                maxLength = 128,
                pattern = "^[A-Za-z0-9._~-]{43,128}$")
        @NonNull
        JsonNode codeVerifier) {

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static RedeemHostPairingRequestDTO fromJson(JsonNode body) {
        // A missing or non-string verifier receives the same response as a wrong verifier.
        return new RedeemHostPairingRequestDTO(body.path("codeVerifier"));
    }

    public @Nullable String verifier() {
        return codeVerifier.stringValue(null);
    }

    @Override
    public String toString() {
        return "RedeemHostPairingRequestDTO";
    }
}
