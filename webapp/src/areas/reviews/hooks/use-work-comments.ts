import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	getFeedbackPlanOptions,
	getFeedbackPlanQueryKey,
	settleFeedbackSendMutation,
} from "@/api/@tanstack/react-query.gen";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import type { LiveReviewData } from "@/areas/reviews/live-review/live-review";
import { workComments } from "@/areas/reviews/live-review/live-review-data";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemIsRetryable,
	problemKeepsLastRead,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";

/**
 * What Hephaestus says on a piece of work. Only its author and the workspace admins may read it, so a
 * refusal shows nothing instead of a failure.
 */
export function useWorkComments(
	workspaceSlug: string,
	itemId: string | undefined,
	review: LiveReviewData | undefined,
) {
	const client = useQueryClient();
	const path = { workspaceSlug, itemId: itemId ?? "" };
	const query = useQuery({
		...getFeedbackPlanOptions({ path }),
		enabled: itemId !== undefined,
		// The Work session decides after the review, so the plan has no end that this page could wait for.
		refetchInterval: ({ state }) => (state.status === "error" ? false : ACTIVE_REVIEW_POLL_MS),
	});
	// The passkey check of an admin who answers for somebody else's work.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const settle = useMutation({
		...settleFeedbackSendMutation(),
		onSuccess: async (plan) => {
			// A read started before the answer can still return the question.
			await client.cancelQueries({ queryKey: getFeedbackPlanQueryKey({ path }) });
			client.setQueryData(getFeedbackPlanQueryKey({ path }), plan);
		},
		onError: (error) => {
			setChallenge(stepUpChallengeOf(error));
		},
	});
	const plan = query.isError && !problemKeepsLastRead(query.error) ? undefined : query.data;
	return {
		comments: plan && review ? workComments(plan, review.checks) : [],
		failure:
			query.isError && problemIsRetryable(query.error)
				? { error: query.error, ...readRetry(query) }
				: undefined,
		settle:
			plan?.canDecide === true
				? {
						pending: settle.isPending ? settle.variables.path.sendKey : undefined,
						failed:
							settle.isError && !stepUpChallengeOf(settle.error)
								? {
										comment: settle.variables.path.sendKey,
										message: problemDetailOf(
											settle.error,
											"We could not save your answer. Try again.",
										),
									}
								: undefined,
						run: (sendKey: string, posted: boolean) =>
							settle.mutate({ path: { ...path, sendKey }, body: { posted } }),
					}
				: undefined,
		challenge,
		dismissChallenge: () => setChallenge(undefined),
	};
}
