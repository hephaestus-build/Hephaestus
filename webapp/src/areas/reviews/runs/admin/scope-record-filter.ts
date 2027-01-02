import type { ScopeRecordFilter } from "./ReviewScopeFilters";
import type { ReviewSelectionRead } from "./use-review-selection";

/** The pill of the one record that the address narrows a list to. */
export function scopeRecordFilter(read: ReviewSelectionRead): ScopeRecordFilter | undefined {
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
