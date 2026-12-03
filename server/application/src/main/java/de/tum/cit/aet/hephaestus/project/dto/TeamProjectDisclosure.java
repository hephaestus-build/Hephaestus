package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What joining a team project means for the person, as fixed facts that the page states in its own words. The server
 * owns the facts; the page owns the sentences.
 */
@Schema(description = "A fact that the page states before and after a person joins a team project")
public enum TeamProjectDisclosure {
    /**
     * Joining also makes the person a {@code MEMBER} of the workspace. Sent only to a person who is not a member yet.
     * Leaving the team keeps the workspace membership.
     */
    JOINING_ADDS_WORKSPACE_MEMBERSHIP,
    /** Course staff read the team's versions, reviews, feedback and decisions. Students hear so at course start. */
    STAFF_CAN_READ_TEAM_WORK,
    /** A new member reads the team's whole history, as in any shared team tool (ADR 0165). */
    TEAM_HISTORY_IS_SHARED,
    /** The course sets the AI for team work. Joining asks no AI question (ADR 0165). */
    COURSE_AI_RULE,
    /** The person's own conversations stay private. Joining a team shares none of them. */
    PERSONAL_CONVERSATIONS_STAY_PRIVATE,
    /**
     * Turning off AI applies to the person's own conversations only; to stop taking part, they leave the team. What
     * they contributed before they leave stays in the team's reviews.
     */
    LEAVING_KEEPS_PAST_CONTRIBUTIONS
}
