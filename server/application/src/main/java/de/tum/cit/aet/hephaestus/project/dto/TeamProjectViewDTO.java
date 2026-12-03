package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "A team project as its readers see it: its name and the names of its current members. It never"
                + " carries a role, a date, a login or a former member")
public record TeamProjectViewDTO(
        @NonNull UUID id, @NonNull String name, @NonNull List<TeamProjectViewMemberDTO> members) {}
