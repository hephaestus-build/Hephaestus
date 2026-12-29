package de.tum.cit.aet.hephaestus.practices.contract;

public enum FeedbackDestination {
    ON_WORK,
    PRACTICE_PAGE,
    /** Earlier feedback with a conversation receipt. New feedback uses the work or the practice page. */
    CONVERSATION;
}
