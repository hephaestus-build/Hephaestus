import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	getReviewFeedbackOptions,
	recheckFeedbackDeliveryMutation,
	retryFeedbackMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewFeedbackDetail } from "@/api/types.gen";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { isDeliveryInProgress } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { deliveryCheck, withdrawalCorrection } from "@/areas/reviews/vocabulary/feedback-send-defs";
import { type PanelState, panelState } from "@/components/common/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** How often feedback still being sent, checked, or removed is re-read until it settles. */
export const DELIVERY_POLL_MS = 2000;

/** How often feedback is re-read while a comment waits to be taken back. The server does not say if a try runs. */
const MARKED_COMMENT_POLL_MS = 10_000;

const READS_OF_FEEDBACK: ReadonlySet<string> = new Set([
	...PRACTICE_REVIEW_READS,
	"getOwnPracticeProfileOverview",
	"getOwnPracticePageFeedback",
]);

interface FeedbackController {
	feedback: PanelState<{ feedback: ReviewFeedbackDetail }>;
	onRetryRemoval: () => void;
	isRetryingRemoval: boolean;
	onCheckDelivery: () => void;
	isCheckingDelivery: boolean;
}

export function useFeedbackController(
	workspaceSlug: string,
	feedbackId: string,
): FeedbackController {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, feedbackId };
	const feedbackOptions = getReviewFeedbackOptions({ path });
	const feedbackQuery = useQuery({
		...feedbackOptions,
		refetchInterval: ({ state: { data } }) => {
			if (data === undefined) {
				return false;
			}
			if (
				isDeliveryInProgress(data) ||
				deliveryCheck(data) === "checking" ||
				withdrawalCorrection(data) === "pending"
			) {
				return DELIVERY_POLL_MS;
			}
			return data.markedComment === "ON_WORK" ? MARKED_COMMENT_POLL_MS : false;
		},
	});
	const retry = useMutation({
		...retryFeedbackMutation(),
		onSettled: async () => invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_FEEDBACK),
		onSuccess: () => {
			toast.success("Trying to remove the comment again");
		},
		onError: (error) => {
			toast.error("We could not retry the removal", { description: problemDetailOf(error) });
		},
	});

	const recheck = useMutation({
		...recheckFeedbackDeliveryMutation(),
		onSettled: async () => invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_FEEDBACK),
		onSuccess: () => {
			toast.success("Checking whether the comment appeared", {
				description: "This posts nothing.",
			});
		},
		onError: (error) => {
			toast.error("We could not check delivery", { description: problemDetailOf(error) });
		},
	});

	return {
		feedback: panelState(feedbackQuery, (feedback) => ({ status: "ready" as const, feedback })),
		isRetryingRemoval: retry.isPending,
		onRetryRemoval: () => retry.mutate({ path }),
		isCheckingDelivery: recheck.isPending,
		onCheckDelivery: () => recheck.mutate({ path }),
	};
}
