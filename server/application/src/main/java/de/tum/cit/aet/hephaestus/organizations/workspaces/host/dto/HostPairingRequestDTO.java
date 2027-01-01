package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "A pending pairing request, as the approval page shows it")
public record HostPairingRequestDTO(
        @NonNull UUID pairingId,
        @NonNull InstalledClientKind clientKind,

        @Schema(description = "What the host calls this install") @NonNull
        String deviceLabel,

        @NonNull Instant createdAt,
        @NonNull Instant expiresAt,

        @Schema(
                description = "Three codes in display order: the one that the editor shows and two others. The member"
                        + " picks the one that their editor shows.")
        @NonNull
        List<String> codeChoices) {}
