package de.tum.cit.aet.hephaestus.project.dto;

import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Submitted;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The version that holds a submission: the new one, or the one that already held the same draft. */
public record HostSubmittedVersionDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) long itemId,
        @NonNull UUID versionId,
        @Schema(requiredMode = RequiredMode.REQUIRED) int sequence,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean created,
        @NonNull Instant submittedAt,
        @NonNull Instant expiresAt,

        @Schema(
                description =
                        "The source key that the version's snapshot carries. Where an existing version already held"
                                + " the document, its own key, or none: the editor keeps this key on the node.")
        @Nullable
        UUID sourceKey) {

    public static HostSubmittedVersionDTO from(Submitted version) {
        return new HostSubmittedVersionDTO(
                version.itemId(),
                version.versionId(),
                version.sequence(),
                version.created(),
                version.submittedAt(),
                version.expiresAt(),
                version.sourceKey());
    }
}
