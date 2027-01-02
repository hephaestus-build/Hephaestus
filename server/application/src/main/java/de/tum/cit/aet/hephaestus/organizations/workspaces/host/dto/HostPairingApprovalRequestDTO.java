package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

@Schema(description = "The code that the member picked, and the account that the page showed")
public record HostPairingApprovalRequestDTO(
        @Schema(description = "One of the request's three codes") @NonNull @NotNull @Size(max = 32)
        String userCode,

        @Schema(
                description = "The account that the approval page showed when the member picked the code. The"
                        + " approval changes nothing when the signed-in account is another one (account-changed).")
        @NonNull
        @NotNull
        Long expectedAccountId) {}
