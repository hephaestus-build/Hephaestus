package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "The account that the approval page showed")
public record HostPairingRefusalRequestDTO(
        @Schema(
                description = "The account that the approval page showed when the member refused. The refusal"
                        + " changes nothing when the signed-in account is another one (account-changed).")
        @NonNull
        @NotNull
        Long expectedAccountId) {}
