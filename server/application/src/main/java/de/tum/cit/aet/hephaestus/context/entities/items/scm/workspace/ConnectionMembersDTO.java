package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Whether people from a connection can join the workspace, and what that does")
public record ConnectionMembersDTO(
        @NonNull @Schema(description = "Whether people from this connection can join the workspace")
        Boolean enabled,

        @NonNull
        @Schema(
                description =
                        "Whether an admin at the provider becomes an admin of the workspace. Every other connection makes only members")
        Boolean setsRoles,

        @Nullable @Schema(description = "How many people the connection lists; absent when Hephaestus does not know it")
        Long listed,

        @Nullable
        @Schema(
                description =
                        "How many of the listed people are not a member and would join; absent when Hephaestus does not know it")
        Long joining,

        @NonNull
        @Schema(
                description =
                        "How many current members leave when people from this connection can no longer join or the connection ends")
        Long onlyThroughThis) {}
