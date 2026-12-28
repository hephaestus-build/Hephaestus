package de.tum.cit.aet.hephaestus.mentor.spi;

public enum FeedbackClosedBy {
    WORK,
    WORK_FINISHED,
    DEVELOPER,
    PRACTICE_CHANGED,
    /** The developer disagrees with the feedback. It resolves nothing, and only the developer's own page says it. */
    DISAGREED;
}
