package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Submitted;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The version that holds a submission: the new one, or the one that already held the same draft. */
public record HostSubmittedVersionDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) long itemId,
        @NonNull UUID versionId,
        @Schema(requiredMode = RequiredMode.REQUIRED) int sequence,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean created,
        @NonNull Instant submittedAt,
        @NonNull Instant expiresAt) {

    public static HostSubmittedVersionDTO from(Submitted version) {
        return new HostSubmittedVersionDTO(
                version.itemId(),
                version.versionId(),
                version.sequence(),
                version.created(),
                version.submittedAt(),
                version.expiresAt());
    }
}
