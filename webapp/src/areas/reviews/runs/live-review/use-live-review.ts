import { useQuery } from "@tanstack/react-query";
import {
	getMyEvaluationTraceOptions,
	getOwnCheckOptions,
	getReviewCheckOptions,
	getReviewOptions,
} from "@/api/@tanstack/react-query.gen";
import { useEvidenceReads } from "@/runtime/tanstack-query/use-evidence-read";
import type { RecordedResult } from "./live-review-data";

export interface LiveReviewAddress {
	workspaceSlug: string;
	reviewId: string;
	/** The reader looks at a review of their own work, through their own reads. */
	own: boolean;
	/** Only this run of the review. */
	run?: string;
}

export type LiveReviewRead = ReturnType<typeof useLiveReview>;

/** One Hephaestus review with the results of its checks. The traces of its runs belong to Evaluation. */
export function useLiveReview({ workspaceSlug, reviewId, own, run }: LiveReviewAddress) {
	const path = { workspaceSlug, reviewId };
	const fresh = { gcTime: 0, staleTime: 0, retry: false };
	const personal = useQuery({ ...getMyEvaluationTraceOptions({ path }), ...fresh, enabled: own });
	const operational = useQuery({ ...getReviewOptions({ path }), ...fresh, enabled: !own });
	const query = own ? personal : operational;
	const review = query.data;
	const runs =
		review === undefined || ("audience" in review && review.audience !== "OPERATIONAL")
			? []
			: review.runs.filter(
					(row) =>
						(run === undefined || run === row.run) &&
						// The steps of a conversation are private. An operational reader never reads them.
						(own || row.kind === "review" || row.kind === "test"),
				);

	const recorded = [...new Set((review?.outcomes ?? []).flatMap((item) => item.checkId ?? []))];
	// A recorded Check holds quotes from the work.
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

	return {
		query,
		review,
		/** The workflow runs that the reader may see. */
		runs,
		checks,
		feedbackAfterReview:
			review && "review" in review
				? review.review.feedbackAfterReview
				: review?.feedbackAfterReview,
		/**
		 * The review has no workflow run that the reader may see: an earlier review, or one that is not
		 * operational. The host then shows the review without its runs.
		 */
		absent:
			(query.isError && query.data === undefined) || (review !== undefined && runs.length === 0),
	};
}
