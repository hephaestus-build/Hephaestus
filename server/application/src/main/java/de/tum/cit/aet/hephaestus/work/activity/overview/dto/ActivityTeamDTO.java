package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Two tools can give the same number to a team and a group, so the key of the place tells them apart. */
public record ActivityTeamDTO(
        @NonNull @Schema(description = "The key of the team or group, as the pages of People use it.")
        String key,

        @NonNull ProviderReference reference,

        @Nullable @Schema(description = "The key of the team or group that contains it, if the reader sees that one.")
        String parentKey) {}
