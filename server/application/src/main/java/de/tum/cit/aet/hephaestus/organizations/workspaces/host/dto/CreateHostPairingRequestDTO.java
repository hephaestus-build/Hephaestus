package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;

@Schema(description = "An editor host's request to pair with a member's account")
public record CreateHostPairingRequestDTO(
        @Schema(
                description = "What the host is. A kind that is not an editor host is refused.",
                allowableValues = "FIGMA_PLUGIN")
        @NonNull
        @NotNull
        InstalledClientKind clientKind,

        @Schema(
                description = "What the member calls this install, such as the editor and the device. The Settings"
                        + " list of sessions shows it. Letters, digits, spaces and . _ ( ) ' , - only; at most 64."
                        + " Not only spaces.")
        @NonNull
        @NotNull
        @Pattern(regexp = "(?=.*[^ ])[\\p{L}\\p{N} ._()',-]{1,64}")
        String deviceLabel,

        @Schema(description = "The base64url SHA-256 of the host's code verifier, without padding (RFC 7636)")
        @NonNull
        @NotNull
        @Pattern(regexp = "[A-Za-z0-9_-]{43}")
        String codeChallenge,

        @Schema(description = "Only S256", allowableValues = "S256") @NonNull @NotNull @Pattern(regexp = "S256")
        String codeChallengeMethod) {}
