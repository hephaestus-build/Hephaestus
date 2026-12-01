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
