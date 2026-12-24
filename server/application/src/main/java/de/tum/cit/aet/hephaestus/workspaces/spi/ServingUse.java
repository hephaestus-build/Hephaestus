package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;

/** What the work is for, when somebody asks whether it may go on for a person. */
public enum ServingUse {
    /** The start of a review. */
    REVIEW,
    /**
     * A review that has started, and the feedback that comes from it. An admin who hides somebody stops only the start of
     * reviews.
     */
    STARTED_REVIEW,
    /** A question that a person asks for themselves. */
    PERSONAL_QUESTION,
    /** A question that a member of a project team asks about the team's work. */
    TEAM_QUESTION,
    /** A model reads work that holds words of the person. Asked for each writer alone, who need not be a member. */
    WROTE_IN;

    boolean isReview() {
        return this == REVIEW || this == STARTED_REVIEW;
    }

    public AiModelScope scope(WorkspaceKind kind) {
        return switch (this) {
            case REVIEW, STARTED_REVIEW -> kind == WorkspaceKind.TEAM ? AiModelScope.TEAM_REVIEW : AiModelScope.PERSON;
            case PERSONAL_QUESTION, TEAM_QUESTION -> AiModelScope.PERSON;
            case WROTE_IN -> AiModelScope.WORKSPACE;
        };
    }
}
