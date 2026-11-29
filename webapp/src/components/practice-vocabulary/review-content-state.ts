import type { ReviewContentState } from "@/api/types.gen";

/**
 * What a review says in place of the content that a read does not show (ADR 0167 decision 3). A
 * team review's findings stay with its team. Once the submitted version that a review read ends, it
 * shows no evidence, and the words name no cause: a withdrawal, an expiry and an erasure read alike.
 */
export const WITHHELD_CONTENT = {
	HIDDEN: "Only the team sees what this review found.",
	UNAVAILABLE: "Evidence no longer available",
} as const satisfies Record<Exclude<ReviewContentState, "SHOWN">, string>;

/** The words that stand for the review's content, or undefined where the read shows it. */
export function withheldContentWords(state: ReviewContentState): string | undefined {
	return state === "SHOWN" ? undefined : WITHHELD_CONTENT[state];
}
