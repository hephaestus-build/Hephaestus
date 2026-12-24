package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;

/** What the work is for, when somebody asks whether it may go on for a person. */
public enum ServingUse {
    /** A review, and the feedback that comes from it. */
    REVIEW,
    /** A question that a person asks for themselves. */
    PERSONAL_QUESTION,
    /** A question that a member of a project team asks about the team's work. */
    TEAM_QUESTION,
    /** A model reads work that holds words of the person. Asked for each writer alone, who need not be a member. */
    WROTE_IN;

    public AiModelScope scope(WorkspaceKind kind) {
        return switch (this) {
            case REVIEW -> kind == WorkspaceKind.TEAM ? AiModelScope.TEAM_REVIEW : AiModelScope.PERSON;
            case PERSONAL_QUESTION, TEAM_QUESTION -> AiModelScope.PERSON;
            case WROTE_IN -> AiModelScope.WORKSPACE;
        };
    }
}
