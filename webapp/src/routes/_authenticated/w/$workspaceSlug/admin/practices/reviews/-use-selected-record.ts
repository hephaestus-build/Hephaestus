import { useTracedItem } from "@/modules/evaluation/traces/use-traced-item";
import { useWorkspaceFeedback } from "@/modules/mentoring/conversations/feedback/use-workspace-feedback";
import { useReviewSelection } from "@/modules/reviews/history/lists/use-review-selection";
import { scopeRecordFilter } from "@/modules/reviews/history/lists/use-scope-record-filter";
import { parseSelectionSearch, readScopedRecord } from "@/modules/reviews/history/review-selection";

/** The record that the address narrows the lists to, read by the module that owns it. */
export function useSelectedRecord(
	workspaceSlug: string,
	scope: ReturnType<typeof parseSelectionSearch>,
) {
	const selection = readScopedRecord(scope);
	return useReviewSelection(workspaceSlug, scope, {
		item: useTracedItem(workspaceSlug, selection?.kind === "item" ? selection.itemId : undefined),
		feedback: useWorkspaceFeedback(
			workspaceSlug,
			selection?.kind === "feedback" ? selection.feedbackId : undefined,
		),
	});
}

/** The pill of that record in the filters of a list. */
export function useScopeRecordFilter(workspaceSlug: string, search: unknown) {
	return scopeRecordFilter(useSelectedRecord(workspaceSlug, parseSelectionSearch(search)));
}
