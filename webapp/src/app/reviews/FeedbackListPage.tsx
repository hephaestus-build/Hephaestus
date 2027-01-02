import type { ReviewFeedback } from "@/api/types.gen";
import {
	clearedFeedbackFilter,
	hasFeedbackFilter,
} from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import { FeedbackResults } from "@/modules/mentoring/conversations/feedback/delivery/FeedbackResults";
import type { FacetSource } from "@/modules/reviews/history/facet-source";
import { RecordRowActions } from "@/modules/reviews/history/RecordRowActions";
import {
	clearedScope,
	clearedScopeFilters,
	hasAppliedScope,
	readScope,
} from "@/modules/reviews/history/review-scope";
import { readSelection } from "@/modules/reviews/history/review-selection";
import type { ScopeRecordFilter } from "@/modules/reviews/history/ReviewScopeFilters";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import type { FeedbackSearch } from "./feedback-search";
import { FeedbackFilters } from "./FeedbackFilters";

export interface FeedbackListPageProps {
	search: FeedbackSearch;
	onSearchChange: (patch: Partial<FeedbackSearch>) => void;
	/** The feedback the current `search` selects, as far as it is loaded. */
	feedback: PagedListState<ReviewFeedback>;
	practices: FacetSource;
	/** The one record the scope is filtered to, by name, for its pill. */
	record?: ScopeRecordFilter;
}

/** The Feedback tab of Reviews: the scope and the row menus of its lists around the feedback. */
export function FeedbackListPage({
	search,
	onSearchChange,
	feedback,
	...filters
}: FeedbackListPageProps) {
	const narrowed = hasFeedbackFilter(search) || hasAppliedScope("feedback", readScope(search));
	const tracked = readSelection(search);
	return (
		<section aria-label="Feedback" className="space-y-4">
			<FeedbackFilters
				{...filters}
				search={search}
				onPatch={onSearchChange}
				onReset={() => onSearchChange(clearedFeedbackFilter())}
				onClearScope={() => onSearchChange(clearedScope())}
				total={
					feedback.status === "ready" && feedback.isStale !== true ? feedback.total : undefined
				}
			/>
			<FeedbackResults
				feedback={feedback}
				onClearFilters={
					narrowed
						? () => onSearchChange({ ...clearedFeedbackFilter(), ...clearedScopeFilters() })
						: undefined
				}
				trackedId={tracked?.kind === "feedback" ? tracked.feedbackId : undefined}
				rowActions={({ id, reviewId }, name) => (
					<RecordRowActions record={{ kind: "feedback", id }} reviewId={reviewId} name={name} />
				)}
			/>
		</section>
	);
}
