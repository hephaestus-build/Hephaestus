package de.tum.cit.aet.hephaestus.operations.core.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

/**
 * What a person sees after a database restore: when it finished, the time of the backup that the database came from,
 * and whether they dismissed the notice for this restore.
 */
public record RestoreNoticeDTO(
        @NonNull Instant restoredAt,
        @NonNull Instant restorePoint,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean dismissed) {}
