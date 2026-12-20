package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import io.swagger.v3.oas.annotations.media.Schema;

/** What a person asks of the copy on the work. An open code on the wire. */
@Schema(name = "CardCommandKind", description = "An open code: accept a value that the client does not know.")
public enum CardCommandKind {
    WITHDRAW,
    POST_EXACT,
    REQUEST_NEW_COPY,
    EXCLUDE_PROBLEM,
    INCLUDE_PROBLEM;

    /** Whether the command names one problem of the card. */
    public boolean namesProblem() {
        return this == EXCLUDE_PROBLEM || this == INCLUDE_PROBLEM;
    }

    /** Whether the command needs the composer's new words, which arrive with MB-5006. */
    public boolean needsComposer() {
        return this == REQUEST_NEW_COPY || namesProblem();
    }
}
