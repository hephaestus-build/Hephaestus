package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "A team project that the reader is a current member of")
public record TeamProjectRefDTO(@NonNull UUID id, @NonNull String name) {}
