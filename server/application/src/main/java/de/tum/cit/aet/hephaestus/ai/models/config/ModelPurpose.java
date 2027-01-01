package de.tum.cit.aet.hephaestus.ai.models.config;

/** The things a workspace runs an LLM for; at most one {@link WorkspaceModelAssignment} per purpose and data-handling tier. */
public enum ModelPurpose {
    /** Pull-request, issue, and conversation practice review. */
    PRACTICE_REVIEW,
    /** Interactive conversation turns (web SSE and Slack). */
    CONVERSATION;
}
