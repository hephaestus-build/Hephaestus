import type { ReviewFeedback } from "@/api/types.gen";
import { ListRefresh, ListRows } from "@/components/patterns/results/ListRefresh";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import {
	FeedbackReviewChecks,
	type FeedbackReviewChecksState,
	type FeedbackRowsContext,
} from "./FeedbackReviewChecks";

export interface FeedbackResultsProps extends FeedbackRowsContext {
	/** The feedback that the filters select, as far as it is loaded. */
	feedback: PagedListState<ReviewFeedback>;
	/** Clears each filter that narrows the list. Absent while nothing narrows it. */
	onClearFilters?: () => void;
	/** True while the filters hold one practice or one group. */
	narrowedToPractice?: boolean;
}

/** The practice of personal feedback comes from a personal check, so the server never matches on it. */
const PERSONAL_FEEDBACK_NOTE =
	"Feedback from personal reviews stays off this list while you filter by practice or group.";

/** The feedback under the filters of its page: the rows, the next page, and a refresh that failed. */
export function FeedbackResults({
	feedback,
	onClearFilters,
	narrowedToPractice = false,
	...rows
}: FeedbackResultsProps) {
	return (
		<>
			{narrowedToPractice && (
				<p className="text-sm text-muted-foreground">{PERSONAL_FEEDBACK_NOTE}</p>
			)}
			{feedback.status !== "ready" && <FeedbackReviewChecks {...rows} state={feedback} />}
			{feedback.status === "ready" && (
				<>
					<ListRefresh failure={feedback.refreshFailure} noun="feedback" />
					<ListRows stale={feedback.isStale}>
						<FeedbackReviewChecks
							{...rows}
							state={resultsState(feedback.rows, onClearFilters)}
							loadingMore={feedback.isLoadingMore ? LOADING_MORE_ROWS : undefined}
						/>
					</ListRows>
					{feedback.rows.length > 0 && <LoadMore {...feedback} items="more feedback" />}
				</>
			)}
		</>
	);
}

function resultsState(
	rows: ReviewFeedback[],
	onClearFilters: (() => void) | undefined,
): FeedbackReviewChecksState {
	if (rows.length > 0) {
		return { status: "ready", feedback: rows };
	}
	return onClearFilters
		? { status: "empty", filtered: true, onClearFilters }
		: { status: "empty", filtered: false };
}
