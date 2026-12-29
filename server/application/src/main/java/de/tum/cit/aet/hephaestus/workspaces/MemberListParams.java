package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch.MemberFilter;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import org.jspecify.annotations.Nullable;

public record MemberListParams(
        @Nullable String q,

        @Parameter(schema = @Schema(type = "string")) @Positive @Nullable
        Long team,

        @Parameter(
                description = "Only current members whose account is active",
                schema = @Schema(type = "boolean", defaultValue = "false"))
        @Nullable
        Boolean active,

        @Schema(defaultValue = "false") @Nullable Boolean hidden,
        @Schema(defaultValue = "false") @Nullable Boolean former,
        @Schema(defaultValue = "false") @Nullable Boolean withoutTeam,
        @Nullable MemberFilter filter,

        @Parameter(schema = @Schema(type = "string")) @Positive @Nullable
        Long accountId) {}
