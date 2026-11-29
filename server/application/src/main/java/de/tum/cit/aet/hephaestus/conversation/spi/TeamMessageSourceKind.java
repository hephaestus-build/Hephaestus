package de.tum.cit.aet.hephaestus.conversation.spi;

/**
 * What a source of a team message is. The database refuses {@code SUMMARY} and {@code ADVICE} until the change that adds
 * their table adds their admission and their redaction.
 */
public enum TeamMessageSourceKind {
    RESULT,
    PROBLEM,
    REVIEW,
    DECISION,
    MESSAGE,
    SUMMARY,
    ADVICE,
    VERSION
}
