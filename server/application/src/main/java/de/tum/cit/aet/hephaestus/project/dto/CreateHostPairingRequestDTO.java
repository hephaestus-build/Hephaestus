package de.tum.cit.aet.hephaestus.project.dto;

import de.tum.cit.aet.hephaestus.project.HostKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;

@Schema(description = "An editor host's request to pair with a member's team project")
public record CreateHostPairingRequestDTO(
        @NonNull @NotNull HostKind hostKind,

        @Schema(description = "The base64url SHA-256 of the host's code verifier, without padding (RFC 7636)")
        @NonNull
        @NotNull
        @Pattern(regexp = "[A-Za-z0-9_-]{43}")
        String codeChallenge,

        @Schema(description = "Only S256", allowableValues = "S256") @NonNull @NotNull @Pattern(regexp = "S256")
        String codeChallengeMethod) {}
