import { feedbackFacets } from "@/modules/mentoring/conversations/feedback/delivery/feedback-facets";
import { hasFeedbackFilter } from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import type { FacetSource } from "@/modules/reviews/history/facet-source";
import type { PracticeFacetOption } from "@/modules/reviews/history/practice-facet";
import { readScope } from "@/modules/reviews/history/review-scope";
import { ReviewFilterBar } from "@/modules/reviews/history/ReviewFilterBar";
import type { ScopeRecordFilter } from "@/modules/reviews/history/ReviewScopeFilters";

import type { FeedbackSearch } from "./feedback-search";

export interface FeedbackFiltersProps {
	search: FeedbackSearch;
	/** Reports one changed facet. The caller sends the reader back to page one. */
	onPatch: (patch: Partial<FeedbackSearch>) => void;
	/** Clears this list's own facets. The shared scope stays. */
	onReset: () => void;
	/** Clears the shared scope, on this tab and every tab after it. */
	onClearScope: () => void;
	practices: FacetSource<PracticeFacetOption>;
	/** How many rows the filters currently select, or `undefined` while that is unknown. */
	total: number | undefined;
	/** The one record the scope is filtered to, by name; absent for none, or for a selection. */
	record?: ScopeRecordFilter;
}

/** The scope that every list of Reviews shares, then the filters that only feedback has. */
export function FeedbackFilters({ search, onPatch, ...bar }: FeedbackFiltersProps) {
	return (
		<ReviewFilterBar
			{...bar}
			{...feedbackFacets(search, onPatch)}
			tab="feedback"
			scope={readScope(search)}
			onChange={onPatch}
			dateTitle="Delivered"
			hasFacet={hasFeedbackFilter(search)}
			noun={["piece of feedback", "pieces of feedback"]}
		/>
	);
}
