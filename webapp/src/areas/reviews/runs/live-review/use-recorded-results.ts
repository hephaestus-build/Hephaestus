import { getOwnCheckOptions, getReviewCheckOptions } from "@/api/@tanstack/react-query.gen";
import { useEvidenceReads } from "@/runtime/tanstack-query/use-evidence-read";

import type { LiveReviewAddress } from "./live-review";
import type { RecordedResult } from "./live-review-data";

/** The checks that a review recorded, by their id. A recorded check holds quotes from the work. */
export function useRecordedResults(
	{ workspaceSlug, reviewId, own }: LiveReviewAddress,
	checkIds: readonly string[],
): ReadonlyMap<string, RecordedResult> {
	const recorded = [...new Set(checkIds)];
	const ownChecks = useEvidenceReads(
		recorded.map((checkId) => ({
			...getOwnCheckOptions({ path: { workspaceSlug, checkId } }),
			enabled: own,
		})),
	);
	const reviewChecks = useEvidenceReads(
		recorded.map((checkId) => ({
			...getReviewCheckOptions({ path: { workspaceSlug, checkId } }),
			enabled: !own,
		})),
	);
	const checks = new Map<string, RecordedResult>();
	for (const [index, checkId] of recorded.entries()) {
		const result = (own ? ownChecks : reviewChecks)[index];
		if (result?.reviewId === reviewId) {
			checks.set(checkId, result);
		}
	}
	return checks;
}
