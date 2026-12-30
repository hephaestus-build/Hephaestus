import { parseSelectionSearch } from "@/areas/reviews/admin/practice-reviews/review-selection";
import type { ScopeRecordFilter } from "@/areas/reviews/admin/practice-reviews/ReviewScopeFilters";

import { useReviewSelection } from "./use-review-selection";

export function useScopeRecordFilter(
	workspaceSlug: string,
	search: unknown,
): ScopeRecordFilter | undefined {
	const read = useReviewSelection(workspaceSlug, parseSelectionSearch(search));
	// A piece of feedback or a practice is only ever tracked, never a filter of its own: it has no pill.
	if (
		read.selection === undefined ||
		read.picked ||
		read.selection.kind === "feedback" ||
		read.selection.kind === "practice"
	) {
		return undefined;
	}
	return {
		facet: read.selection.kind,
		name: read.filterName,
		reference: read.name.status === "ready" ? read.name.reference : undefined,
		time: read.name.status === "ready" ? read.name.time : undefined,
	};
}
