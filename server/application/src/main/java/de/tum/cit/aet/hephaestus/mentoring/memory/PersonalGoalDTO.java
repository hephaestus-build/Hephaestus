package de.tum.cit.aet.hephaestus.mentoring.memory;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** The goal in the signed-in account's own words, with the revision of the goal slot. */
public record PersonalGoalDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long revision,
        @Nullable String words,

        @Schema(
                description = "The workspace whose private answers use the goal. Without one, no answer uses it: it was"
                        + " saved outside a workspace or before answers used goals, or the person left the workspace.")
        @Nullable
        UsedIn usedIn) {

    /** One workspace of the account, by its address and its name. */
    public record UsedIn(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String workspaceSlug,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String workspaceName) {}
}
