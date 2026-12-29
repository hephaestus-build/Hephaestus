package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A team, by name")
public record TeamRefDTO(
        @NonNull @Schema(description = "Identifier of the team")
        Long id,

        @NonNull ProviderReference reference) {}
