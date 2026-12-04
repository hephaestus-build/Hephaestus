package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "The code that the member picked, and the one team project the editor may act for")
public record HostPairingApprovalRequestDTO(
        @Schema(description = "One of the request's three codes") @NonNull @NotNull @Size(max = 32)
        String userCode,

        @NonNull @NotNull UUID teamId) {}
