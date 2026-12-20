package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What joining a team project means for the person, as fixed facts that the page states in its own words. The server
 * owns the facts; the page owns the sentences. A preview and a join answer them in this order.
 */
@Schema(description = "A fact that the page states before and after a person joins a team project")
public enum TeamProjectDisclosure {
    /**
     * Joining makes the person a member of the workspace too, with the member role. The preview sends it only when
     * the person is not a current member of the workspace. The join sends it only when this join made the workspace
     * membership, so a repeated join does not send it again.
     */
    JOINING_MAKES_YOU_A_WORKSPACE_MEMBER,
    /**
     * A new member reads the team's whole history, as in any shared team tool (ADR 0165). The preview and the join
     * always send it.
     */
    TEAM_HISTORY_IS_SHARED,
    /**
     * The team AI rule sets the AI for team work. Joining asks no AI question (ADR 0165). The preview and the join always
     * send it.
     */
    TEAM_AI_RULE,
    /**
     * The person's own conversations stay private. Joining a team shares none of them. The preview and the join always
     * send it.
     */
    PERSONAL_CONVERSATIONS_STAY_PRIVATE
}
