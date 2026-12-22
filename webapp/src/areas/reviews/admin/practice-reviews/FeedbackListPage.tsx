import type { ReviewFeedback } from "@/api/types.gen";
import type { FacetSource } from "@/components/common/FacetMultiSelect";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import {
	clearedFeedbackFacets,
	clearedFeedbackFilters,
	FeedbackFilters,
	hasFeedbackFilter,
} from "./FeedbackFilters";
import { FeedbackResults, type FeedbackResultsState } from "./FeedbackResults";
import { clearedScope } from "./review-scope";
import { type FeedbackSearch, scopeQuery } from "./review-search";
import { loadingMoreRows, ReviewListEnd } from "./ReviewListEnd";
import { ReviewListRefresh } from "./ReviewListRefresh";
import type { ScopeRecordFilter } from "./ReviewScopeFilters";
import { ReviewTabIntro } from "./ReviewTabIntro";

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

/** The practice of personal feedback comes from a personal observation, so the server never matches on it. */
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
): FeedbackResultsState {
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
			<ReviewTabIntro tab="feedback" />
			<FeedbackFilters
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedFeedbackFacets())}
				onClearScope={() => onSearchChange(clearedScope())}
				groups={groups}
				practices={practices}
				total={feedback.status === "ready" ? feedback.total : undefined}
				record={record}
			/>
			{narrowsByPractice(search) && (
				<p className="text-sm text-muted-foreground">{PERSONAL_FEEDBACK_NOTE}</p>
			)}
			{feedback.status !== "ready" && <FeedbackResults state={feedback} />}
			{feedback.status === "ready" && (
				<>
					<ReviewListRefresh failure={feedback.refreshFailure} noun="feedback" />
					<FeedbackResults
						state={resultsState(rows, hasFilter ? reset : undefined)}
						loadingMore={loadingMoreRows(feedback)}
					/>
					{rows.length > 0 && <ReviewListEnd {...feedback} noun="feedback" />}
				</>
			)}
		</section>
	);
}
