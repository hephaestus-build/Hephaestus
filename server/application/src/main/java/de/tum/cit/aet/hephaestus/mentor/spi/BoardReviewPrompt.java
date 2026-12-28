package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * The board mentor's call on a sealed board review: the board's packet as input, and the one tool that posts its message.
 * It reads no work place, so it carries no handoff and no public history.
 */
public record BoardReviewPrompt(
        String system, String input, String toolName, String toolDescription, String toolParameters)
        implements ReviewModelCalls.Prompt {
    @Override
    public ReviewModelCalls.Session session() {
        return ReviewModelCalls.Session.BOARD;
    }

    @Override
    public String toString() {
        return "BoardReviewPrompt[toolName=" + toolName + "]";
    }
}
