import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { definitionFor } from "@/components/patterns/status/status-def";
import { toast } from "@/lib/toast";

import {
	createResultMarkMutation,
	getReviewResultOptions,
	removeResultMarkMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ResultLevelProps } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const READS_OF_RESULT_MARKS: ReadonlySet<string> = new Set([
	...PRACTICE_REVIEW_READS,
	"listOwnResults",
	"getOwnResult",
	"getOwnPracticeStandings",
	"getOwnGroupStandings",
	"listOwnGroupReviews",
	"getOwnPracticeProfileOverview",
	"getOwnReview",
	"listOwnReviews",
	"listOwnItemReviews",
	"getOwnItemTrace",
	"getMyReview",
	"getWorkPage",
	"listMyReviews",
	"getOwnPracticePageFeedback",
]);

export function useResultController(
	workspaceSlug: string,
	resultId: string,
	inPlace = false,
): Pick<ResultLevelProps, "result" | "marks"> {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, resultId };
	const options = inPlace ? inlinePasskey : undefined;
	const read = getReviewResultOptions({ path, ...options });
	const resultQuery = useQuery({ ...read, gcTime: 0 });
	useQueryReadRefusal(read.queryKey, resultQuery.isError, resultQuery.error);
	const settled = {
		onError: (error: unknown) => {
			void resultQuery.refetch();
			toast.error("We could not change this result", { description: problemDetailOf(error) });
		},
	};
	const mark = useMutation({
		...createResultMarkMutation(options),
		...settled,
		onSuccess: (created) => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_RESULT_MARKS);
			toast.success(definitionFor(RESULT_MARK_DEFS, created.kind).label);
		},
	});
	const removal = useMutation({
		...removeResultMarkMutation(options),
		...settled,
		onSuccess: () => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_RESULT_MARKS);
			toast.success("Mark removed");
		},
	});

	return {
		result: panelState(resultQuery, (result) => ({ status: "ready" as const, result })),
		marks: {
			pending: mark.isPending || removal.isPending,
			onMark: async (kind, reason) => mark.mutateAsync({ path, body: { kind, reason } }),
			onRemoveMark: async (markId, reason) =>
				removal.mutateAsync({ path: { ...path, markId }, body: { reason } }),
		},
	};
}
