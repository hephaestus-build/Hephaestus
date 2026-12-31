import type { GetWorkCountsData, WorkCounts } from "@/api/types.gen";

import type { Noun, OverviewReviewing } from "./work-overview";

type Query = NonNullable<GetWorkCountsData["query"]>;

/** The requests of one type that merged in these days. */
export function mergedQuery(type: string, days: { from: string; to: string }) {
	return { type: [type], stage: "merged", ...days } satisfies Query;
}

/** Those of them that a person other than the author reviewed. */
export function reviewedQuery(type: string, days: { from: string; to: string }) {
	return { ...mergedQuery(type, days), measure: "first-review" } satisfies Query;
}

/**
 * How many of the merged requests of one type had a review. Both totals are the server's. Without
 * one of them the share is not known, and with nothing merged there is no share: neither has an entry.
 */
export function codeReviewsOf(
	type: { key: string; provider: string; noun: Noun },
	merged: Pick<WorkCounts, "total">,
	reviewed: Pick<WorkCounts, "total">,
): OverviewReviewing | undefined {
	return merged.total === undefined || reviewed.total === undefined || merged.total.count === 0
		? undefined
		: {
				key: type.key,
				provider: type.provider,
				noun: type.noun,
				merged: merged.total,
				reviewed: reviewed.total,
			};
}
