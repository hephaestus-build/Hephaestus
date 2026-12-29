package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema(description = "A contributor hidden from workspace activity")
public record HiddenContributorDTO(
        @NonNull @Schema(description = "Unique identifier of the user")
        Long id,

        @NonNull @Schema(description = "Login/username of the user")
        String login,

        @Schema(description = "Always empty") String email,

        @NonNull ProviderReference reference) {}
