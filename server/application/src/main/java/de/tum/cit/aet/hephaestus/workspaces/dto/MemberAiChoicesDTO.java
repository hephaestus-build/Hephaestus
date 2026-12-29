package de.tum.cit.aet.hephaestus.workspaces.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Current members with active accounts. The list uses the same filter as each count. */
public record MemberAiChoicesDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int inHouseOnly,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int cloud,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int noAi,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int unanswered) {}
