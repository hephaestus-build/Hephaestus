package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Choose whether people from a connection can join the workspace")
public record UpdateConnectionMembersRequestDTO(@NotNull Boolean enabled) {}
