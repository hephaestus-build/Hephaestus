import type { FacetSource } from "@/areas/reviews/runs/admin/facet-source";
import { feedbackFacets } from "@/areas/reviews/runs/admin/feedback-facets";
import { hasFeedbackFilter } from "@/areas/reviews/runs/admin/feedback-filter";
import type { PracticeFacetOption } from "@/areas/reviews/runs/admin/practice-facet";
import { readScope } from "@/areas/reviews/runs/admin/review-scope";
import { ReviewFilterBar } from "@/areas/reviews/runs/admin/ReviewFilterBar";
import type { ScopeRecordFilter } from "@/areas/reviews/runs/admin/ReviewScopeFilters";

import type { FeedbackSearch } from "./feedback-search";

export interface FeedbackFiltersProps {
	search: FeedbackSearch;
	/** Reports one changed facet. The caller sends the reader back to page one. */
	onPatch: (patch: Partial<FeedbackSearch>) => void;
	/** Clears this list's own facets. The shared scope stays. */
	onReset: () => void;
	/** Clears the shared scope, on this tab and every tab after it. */
	onClearScope: () => void;
	groups: FacetSource;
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
			dateTitle="Composed"
			hasFacet={hasFeedbackFilter(search)}
			noun={["piece of feedback", "pieces of feedback"]}
		/>
	);
}
