package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A current member of a team project, by name")
public record TeamProjectViewMemberDTO(@NonNull String displayName) {}
