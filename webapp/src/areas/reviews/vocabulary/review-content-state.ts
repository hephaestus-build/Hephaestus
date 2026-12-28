import type { ReviewContentState } from "@/api/types.gen";

/**
 * What a review says in place of the content that a read does not show (ADR 0167 decision 3). The
 * words name no cause. A team the reader may not read, or a removed team, reads as HIDDEN. Once the
 * submitted version that a review read ends, it shows no evidence: a withdrawal, an expiry and an
 * erasure read alike.
 */
export const WITHHELD_CONTENT = {
	HIDDEN: "Observations are not shown here.",
	UNAVAILABLE: "Evidence no longer available",
} as const;

/**
 * The words that stand for the review's content, or undefined where the read shows it. A public
 * operation's enum is open (ADR 0103 rule 3). A state this client does not know reads as HIDDEN,
 * which claims no cause; "Evidence no longer available" would be false while the evidence exists.
 */
export function withheldContentWords(state: ReviewContentState): string | undefined {
	if (state === "SHOWN") {
		return undefined;
	}
	return state === "UNAVAILABLE" ? WITHHELD_CONTENT.UNAVAILABLE : WITHHELD_CONTENT.HIDDEN;
}

/**
 * What stands for the outcomes of a review whose content the read shows but whose outcome counts it
 * leaves out: staff do not read a person's observations (ADR 0125).
 */
export const PERSONAL_OUTCOMES = "Observations from personal reviews stay private.";

/** What stands for the steps of a personal review: which steps ran can show what the review found. */
export const PERSONAL_STEPS = "The steps of a personal review stay private.";

/**
 * Whether a read carries the review's times as they are. A HIDDEN read carries each time as the start
 * of its UTC day, and lists sort and filter it by that day (ADR 0125 decision 14): it names the day
 * only, never a clock time or a duration. A state this client does not know reads as HIDDEN.
 */
export function showsTimes(state: ReviewContentState): boolean {
	return state === "SHOWN" || state === "UNAVAILABLE";
}

/** What a time that names only its UTC day says on a pointer's title. */
export const UTC_DAY_TITLE = "The day only, in UTC";

/**
 * The local date of the UTC day that a HIDDEN time names. A list that groups its rows by local day
 * puts the row under the day that its cell says.
 */
export function localDateOfUtcDay(at: Date): Date {
	return new Date(at.getUTCFullYear(), at.getUTCMonth(), at.getUTCDate());
}
