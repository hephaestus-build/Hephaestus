package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(
        description =
                "A current member of a team project, by the name the workspace shows for them: the account's"
                        + " display name, which can be a provider login or a generated name, or a placeholder when none is known")
public record TeamProjectViewMemberDTO(@NonNull String displayName) {}
