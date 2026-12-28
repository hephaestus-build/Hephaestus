package de.tum.cit.aet.hephaestus.workspaces.dto;

import de.tum.cit.aet.hephaestus.platform.counts.PeopleCount;
import io.swagger.v3.oas.annotations.media.Schema;

/** Current members with active accounts. The list uses the same filter as each count. */
public record MemberAiChoicesDTO(
        @PeopleCount(exactBecause = "Workspace admins can open the list of members who chose In-house")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int inHouseOnly,

        @PeopleCount(exactBecause = "Workspace admins can open the list of members who chose Cloud")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int cloud,

        @PeopleCount(exactBecause = "Workspace admins can open the list of members who chose No AI")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int noAi,

        @PeopleCount(exactBecause = "Workspace admins can open the list of members who have not chosen")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int unanswered) {}
