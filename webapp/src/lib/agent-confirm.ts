/** What a browser assistant asks the person before it opens the conversation (ADR 0170 decision 3). */
export const OPENS_CONVERSATION =
	"Opens your conversation with Hephaestus and marks its answers read.";

/**
 * The workspace address opens the first page of Mentoring, which can be the conversation or the
 * feedback. A load of either records a read (ADR 0170 decision 7).
 */
export const OPENS_WORKSPACE =
	"Opens the workspace. If it opens on your conversation with Hephaestus or on your feedback, this marks what it shows read.";

/** What a browser assistant asks the person before it starts a review of a piece of work. */
export const STARTS_REVIEW = "Starts a new review of this work.";
