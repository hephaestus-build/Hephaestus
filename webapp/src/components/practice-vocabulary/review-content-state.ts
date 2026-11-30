import type { ReviewContentState } from "@/api/types.gen";

/**
 * What a review says in place of the content that a read does not show (ADR 0167 decision 3). A
 * team review's findings are for its team's members and the workspace's owners and admins. Once the
 * submitted version that a review read ends, it shows no evidence, and the words name no cause: a
 * withdrawal, an expiry and an erasure read alike.
 */
export const WITHHELD_CONTENT = {
	HIDDEN: "Only the team and its staff see what this review found.",
	UNAVAILABLE: "Evidence no longer available",
} as const;

/**
 * The words that stand for the review's content, or undefined where the read shows it. A public
 * operation's enum is open (ADR 0103 rule 3), so a state this client does not know shows nothing.
 */
export function withheldContentWords(state: ReviewContentState): string | undefined {
	if (state === "SHOWN") {
		return undefined;
	}
	return state === "UNAVAILABLE" ? WITHHELD_CONTENT.UNAVAILABLE : WITHHELD_CONTENT.HIDDEN;
}
