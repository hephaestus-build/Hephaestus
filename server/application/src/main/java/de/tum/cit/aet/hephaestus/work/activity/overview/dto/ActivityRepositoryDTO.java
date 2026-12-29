package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

/** The full provider path avoids collisions between repositories with the same name. */
public record ActivityRepositoryDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) long id,
        @NonNull String key,
        @NonNull ProviderReference reference) {}
