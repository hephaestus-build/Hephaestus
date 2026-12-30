package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A team, by name")
public record TeamRefDTO(
        @NonNull @Schema(description = "Identifier of the team")
        Long id,

        @NonNull ProviderReference reference,
        @Nullable Instant requestedAt,
        @Nullable UserInfoDTO requestedBy) {}
