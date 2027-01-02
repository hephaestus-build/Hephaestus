package de.tum.cit.aet.hephaestus.context.queries.people;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A role that a person has in a tool. It is never a role in the workspace")
public record ToolRoleDTO(
        @NonNull String code,

        @NonNull @Schema(description = "What the tool calls the role")
        String name) {}
