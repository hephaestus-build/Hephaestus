package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A pairing request that the member has not approved yet. Waiting is no error")
public record HostPairingPendingDTO(
        @Schema(allowableValues = "PENDING") @NonNull String status) {

    public static final HostPairingPendingDTO PENDING = new HostPairingPendingDTO("PENDING");
}
