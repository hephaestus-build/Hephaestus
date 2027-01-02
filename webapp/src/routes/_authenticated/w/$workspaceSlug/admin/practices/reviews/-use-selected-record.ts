import { useTracedItem } from "@/areas/evaluation/traces/use-traced-item";
import { usePracticeName } from "@/areas/learning/catalog/use-practice-choices";
import { useWorkspaceFeedback } from "@/areas/mentoring/conversations/feedback/use-workspace-feedback";
import {
	parseSelectionSearch,
	readScopedRecord,
} from "@/areas/reviews/runs/admin/review-selection";
import { scopeRecordFilter } from "@/areas/reviews/runs/admin/scope-record-filter";
import { useReviewSelection } from "@/areas/reviews/runs/admin/use-review-selection";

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
		practice: usePracticeName(
			workspaceSlug,
			selection?.kind === "practice" ? selection.practiceSlug : undefined,
		),
	});
}

/** The pill of that record in the filters of a list. */
export function useScopeRecordFilter(workspaceSlug: string, search: unknown) {
	return scopeRecordFilter(useSelectedRecord(workspaceSlug, parseSelectionSearch(search)));
}
