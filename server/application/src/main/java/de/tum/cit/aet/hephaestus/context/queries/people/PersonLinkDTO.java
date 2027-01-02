package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Whether a person linked their account in one connected tool of the workspace")
public record PersonLinkDTO(
        @NonNull IntegrationKind tool,

        @NonNull @Schema(description = "The host of the tool, such as github.com")
        String server,

        @Nullable
        @Schema(description = "The tool's own ID of the team, where the account belongs to one team of the server")
        String team,

        @Nullable @Schema(description = "The name of that team; absent if the tool did not give one")
        String name,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean linked,

        @Nullable
        @Schema(
                description =
                        "The registration ID of the identity provider that links the account. Only for your own missing"
                                + " link, and absent if this instance cannot link it")
        String signIn) {}
