package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "A current member of a team project, by the name the workspace shows for them, the same name as"
                + " on the admin team list. It can be a provider login or a placeholder.")
public record TeamProjectViewMemberDTO(@NonNull String displayName) {}
