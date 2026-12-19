package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

/**
 * What a source of a team message is. An {@code ADVICE} source names a revision of the team's guidance that has its
 * text, also one that newer guidance replaced or retired since; when that revision loses its text or goes, the message
 * loses its text. The database refuses {@code SUMMARY} until a change adds its admission and its redaction.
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
