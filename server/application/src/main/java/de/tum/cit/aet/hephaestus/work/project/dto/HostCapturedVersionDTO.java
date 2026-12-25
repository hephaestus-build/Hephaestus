package de.tum.cit.aet.hephaestus.work.project.dto;

import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The version that holds a member's capture: the new one, or the one that already held the same document. */
public record HostCapturedVersionDTO(
        @NonNull UUID versionId,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean created,
        @NonNull Instant capturedAt,

        @Schema(description = "When Hephaestus deletes the version and the reviews' observations of it") @NonNull
        Instant expiresAt) {

    public static HostCapturedVersionDTO from(Submitted version) {
        return new HostCapturedVersionDTO(
                version.versionId(), version.created(), version.submittedAt(), version.expiresAt());
    }
}
