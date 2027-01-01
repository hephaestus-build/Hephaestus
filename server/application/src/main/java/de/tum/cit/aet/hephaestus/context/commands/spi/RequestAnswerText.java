package de.tum.cit.aet.hephaestus.context.commands.spi;

/** Builds the text of an answer to a request comment on the work. */
@FunctionalInterface
public interface RequestAnswerText {
    /** The body of the comment, without the marker of its delivery key. */
    String requestAnswer(long workspaceId, long itemId, String text);
}
