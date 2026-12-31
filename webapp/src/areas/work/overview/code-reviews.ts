import type { WorkCount } from "@/api/types.gen";

import type { Noun, OverviewReviewing } from "./work-overview";

/**
 * How many of the merged requests of one type had a review. Both numbers are the server's. Without
 * one of them the share is not known, and with nothing merged there is no share: neither has an entry.
 */
export function codeReviewsOf(
	type: { key: string; provider: string; noun: Noun },
	merged: WorkCount | undefined,
	reviewed: WorkCount | undefined,
): OverviewReviewing | undefined {
	return merged === undefined || reviewed === undefined || merged.count === 0
		? undefined
		: { key: type.key, provider: type.provider, noun: type.noun, merged, reviewed };
}
