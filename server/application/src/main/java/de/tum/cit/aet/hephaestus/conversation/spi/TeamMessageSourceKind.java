package de.tum.cit.aet.hephaestus.conversation.spi;

/**
 * What a source of a team message is. An {@code ADVICE} source names the team's current guidance revision; when that
 * revision loses its text or goes, the message loses its text. The database refuses {@code SUMMARY} until a change adds
 * its admission and its redaction.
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
