package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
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

        @NonNull @Schema(description = "URL to the user's avatar image")
        String avatarUrl,

        @NonNull @Schema(description = "Display name of the user")
        String name,

        @NonNull @Schema(description = "URL to the user's profile on the git provider")
        String htmlUrl) {}
