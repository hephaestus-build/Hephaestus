/** What a browser assistant asks the person before it opens the conversation (ADR 0170 decision 3). */
export const OPENS_CONVERSATION =
	"Opens your conversation with Hephaestus and marks its answers read.";

/** A load of the Feedback tab records that the person has seen the feedback (ADR 0170 decision 7). */
export const OPENS_FEEDBACK = "Opens your feedback and records that you have seen it.";

/** A load of the person's own practices records the same. */
export const OPENS_PRACTICE_PROFILE =
	"Opens your practices and records that you have seen the feedback on them.";

/**
 * The workspace address opens the first page of Mentoring, which can be the conversation or the
 * feedback. A load of either records a read (ADR 0170 decision 7).
 */
export const OPENS_WORKSPACE =
	"Opens the workspace. If it opens on your conversation with Hephaestus or on your feedback, this marks what it shows read.";

/** What a browser assistant asks the person before it starts a review of a piece of work. */
export const STARTS_REVIEW = "Starts a new review of this work.";
