import type { ReviewFeedback } from "@/api/types.gen";
import type { FacetSource } from "@/areas/reviews/runs/admin/facet-source";
import {
	clearedFeedbackFilter,
	hasFeedbackFilter,
} from "@/areas/reviews/runs/admin/feedback-filter";
import { FeedbackResults } from "@/areas/reviews/runs/admin/FeedbackResults";
import { RecordRowActions } from "@/areas/reviews/runs/admin/RecordRowActions";
import {
	clearedScope,
	clearedScopeFilters,
	hasAppliedScope,
	readScope,
} from "@/areas/reviews/runs/admin/review-scope";
import { scopeQuery } from "@/areas/reviews/runs/admin/review-search";
import { readSelection } from "@/areas/reviews/runs/admin/review-selection";
import type { ScopeRecordFilter } from "@/areas/reviews/runs/admin/ReviewScopeFilters";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

import type { FeedbackSearch } from "./feedback-search";
import { FeedbackFilters } from "./FeedbackFilters";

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

/** The list sends a practice or a group only when the filter holds exactly one. */
function narrowsByPractice(search: FeedbackSearch): boolean {
	const { practiceSlug, groupSlug } = scopeQuery(search);
	return practiceSlug !== undefined || groupSlug !== undefined;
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
				narrowedToPractice={narrowsByPractice(search)}
				onClearFilters={
					narrowed
						? () => onSearchChange({ ...clearedFeedbackFilter(), ...clearedScopeFilters() })
						: undefined
				}
				trackedId={tracked?.kind === "feedback" ? tracked.feedbackId : undefined}
				rowActions={({ id, reviewId }, name) => (
					<RecordRowActions
						rowId={id}
						record={{ kind: "feedback", id }}
						reviewId={reviewId}
						name={name}
					/>
				)}
			/>
		</section>
	);
}
