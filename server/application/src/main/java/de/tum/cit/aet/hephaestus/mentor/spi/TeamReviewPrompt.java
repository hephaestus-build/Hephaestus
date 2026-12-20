package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * The team mentor's call on a sealed team review: the team's packet as input, and the one tool that posts its message.
 * It reads no work place, so it carries no handoff and no public history.
 */
public record TeamReviewPrompt(
        String system, String input, String toolName, String toolDescription, String toolParameters)
        implements ReviewModelCalls.Prompt {
    @Override
    public ReviewModelCalls.Session session() {
        return ReviewModelCalls.Session.TEAM;
    }

    @Override
    public String toString() {
        return "TeamReviewPrompt[toolName=" + toolName + "]";
    }
}
