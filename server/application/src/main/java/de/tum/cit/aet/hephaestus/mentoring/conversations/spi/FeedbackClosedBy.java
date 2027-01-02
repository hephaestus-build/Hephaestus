package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

public enum FeedbackClosedBy {
    WORK,
    DEVELOPER,
    PRACTICE_CHANGED,
    /** The developer disagrees with the feedback. It resolves nothing, and only the developer's own page says it. */
    DISAGREED;
}
