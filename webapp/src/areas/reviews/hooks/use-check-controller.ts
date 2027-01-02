import { useMutation, useQueryClient } from "@tanstack/react-query";
import { definitionFor } from "@/components/patterns/status/status-def";
import { toast } from "@/lib/toast";

import {
	createCheckMarkMutation,
	getReviewCheckOptions,
	getReviewCheckQueryKey,
	removeCheckMarkMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CheckLevelProps } from "@/areas/reviews/runs/admin/CheckLevel";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/runs/admin/review-search";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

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

export function useCheckController(
	workspaceSlug: string,
	checkId: string,
): Pick<CheckLevelProps, "check" | "marks"> {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, checkId };
	const read = useEvidenceRead(getReviewCheckOptions({ path }));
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
		check: read.status === "ready" ? { status: "ready", check: read.data } : read,
		marks: {
			pending: mark.isPending || removal.isPending,
			onMark: async (kind, reason) => mark.mutateAsync({ path, body: { kind, reason } }),
			onRemoveMark: async (markId, reason) =>
				removal.mutateAsync({ path: { ...path, markId }, body: { reason } }),
		},
	};
}
