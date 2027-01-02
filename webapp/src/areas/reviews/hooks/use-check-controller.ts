import { useMutation, useQueryClient } from "@tanstack/react-query";
import type { CheckMarkKind } from "@/api/types.gen";
import { useReviewCheck } from "@/areas/reviews/runs/use-check-record";
import { definitionFor } from "@/components/patterns/status/status-def";
import { toast } from "@/lib/toast";

import {
	createCheckMarkMutation,
	getReviewCheckQueryKey,
	removeCheckMarkMutation,
} from "@/api/@tanstack/react-query.gen";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/runs/review-reads";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

const READS_OF_CHECK_MARKS: ReadonlySet<string> = new Set([
	...PRACTICE_REVIEW_READS,
	"listOwnChecks",
	"getOwnCheck",
	"getOwnPracticeStandings",
	"getOwnGroupStandings",
	"listOwnGroupReviews",
	"getOwnPracticeProfileOverview",
	"getOwnReview",
	"listOwnReviews",
	"listOwnItemReviews",
	"getOwnItemEvaluationTrace",
	"listMyReviews",
	"getOwnPracticePageFeedback",
]);

export function useCheckController(workspaceSlug: string, checkId: string) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, checkId };
	const read = useReviewCheck(workspaceSlug, checkId);
	const settled = {
		onError: (error: unknown) => {
			void queryClient.invalidateQueries({ queryKey: getReviewCheckQueryKey({ path }) });
			toast.error("We could not change this check", { description: problemDetailOf(error) });
		},
	};
	const mark = useMutation({
		...createCheckMarkMutation(),
		...settled,
		onSuccess: (created) => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_CHECK_MARKS);
			toast.success(definitionFor(CHECK_MARK_DEFS, created.kind).label);
		},
	});
	const removal = useMutation({
		...removeCheckMarkMutation(),
		...settled,
		onSuccess: () => {
			void invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_CHECK_MARKS);
			toast.success("Mark removed");
		},
	});

	return {
		check: read.status === "ready" ? { status: "ready" as const, check: read.data } : read,
		marks: {
			pending: mark.isPending || removal.isPending,
			onMark: async (kind: CheckMarkKind, reason: string) =>
				mark.mutateAsync({ path, body: { kind, reason } }),
			onRemoveMark: async (markId: string, reason: string) =>
				removal.mutateAsync({ path: { ...path, markId }, body: { reason } }),
		},
	};
}
