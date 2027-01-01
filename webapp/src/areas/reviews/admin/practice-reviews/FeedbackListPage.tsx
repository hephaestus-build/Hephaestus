import type { ReviewFeedback } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/admin/practice-reviews/facet-source";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import {
	clearedFeedbackFacets,
	clearedFeedbackFilters,
	FeedbackFilters,
	hasFeedbackFilter,
} from "./FeedbackFilters";
import { FeedbackReviewChecks, type FeedbackReviewChecksState } from "./FeedbackReviewChecks";
import { clearedScope } from "./review-scope";
import { type FeedbackSearch, scopeQuery } from "./review-search";
import { ReviewListRefresh, ReviewListRows } from "./ReviewListRefresh";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";

export interface FeedbackListPageProps {
	search: FeedbackSearch;
	onSearchChange: (patch: Partial<FeedbackSearch>) => void;
	/** The feedback the current `search` selects, as far as it is loaded. */
	feedback: PagedListState<ReviewFeedback>;
	groups: FacetSource;
	practices: FacetSource;
	/** The one record the scope is filtered to, by name, for its pill. */
	record?: ScopeRecordFilter;
}

/** The practice of personal feedback comes from a personal check, so the server never matches on it. */
const PERSONAL_FEEDBACK_NOTE =
	"Feedback from personal reviews stays off this list while you filter by practice or group.";

/** The list sends a practice or a group only when the filter holds exactly one. */
function narrowsByPractice(search: FeedbackSearch): boolean {
	const { practiceSlug, groupSlug } = scopeQuery(search);
	return practiceSlug !== undefined || groupSlug !== undefined;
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

export function FeedbackListPage({
	search,
	onSearchChange,
	feedback,
	groups,
	practices,
	record,
}: FeedbackListPageProps) {
	const rows = feedback.status === "ready" ? feedback.rows : [];
	const hasFilter = hasFeedbackFilter(search);
	const reset = () => onSearchChange(clearedFeedbackFilters());

	return (
		<section aria-label="Feedback" className="space-y-4">
			<FeedbackFilters
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedFeedbackFacets())}
				onClearScope={() => onSearchChange(clearedScope())}
				groups={groups}
				practices={practices}
				total={
					feedback.status === "ready" && feedback.isStale !== true ? feedback.total : undefined
				}
				record={record}
			/>
			{narrowsByPractice(search) && (
				<p className="text-sm text-muted-foreground">{PERSONAL_FEEDBACK_NOTE}</p>
			)}
			{feedback.status !== "ready" && <FeedbackReviewChecks state={feedback} />}
			{feedback.status === "ready" && (
				<>
					<ReviewListRefresh failure={feedback.refreshFailure} noun="feedback" />
					<ReviewListRows stale={feedback.isStale}>
						<FeedbackReviewChecks
							state={resultsState(rows, hasFilter ? reset : undefined)}
							loadingMore={feedback.isLoadingMore ? LOADING_MORE_ROWS : undefined}
						/>
					</ReviewListRows>
					{rows.length > 0 && <LoadMore {...feedback} items="more feedback" />}
				</>
			)}
		</section>
	);
}
