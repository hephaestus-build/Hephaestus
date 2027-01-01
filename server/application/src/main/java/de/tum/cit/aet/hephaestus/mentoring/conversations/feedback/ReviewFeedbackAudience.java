package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

/** For whom a review's feedback is recorded. */
enum ReviewFeedbackAudience {
    /** Everybody who can read the work. */
    WORK,
    /** One person. Only that person may learn that the record exists. */
    PERSON,
    /** Everybody who opens the board that the review names. */
    BOARD
}
