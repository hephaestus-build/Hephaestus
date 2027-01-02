import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	getFeedbackDeliveriesOptions,
	getFeedbackDeliveriesQueryKey,
	removeFeedbackCommentMutation,
	settleFeedbackSendMutation,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackDeliveries } from "@/api/types.gen";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemIsRetryable,
	problemKeepsLastRead,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { workComments, type CheckedProblems } from "./work-comments";

/**
 * What Hephaestus says on a piece of work. Only its author and the workspace admins may read it, so a
 * refusal shows nothing instead of a failure.
 */
export function useWorkComments(
	workspaceSlug: string,
	itemId: string,
	checks: readonly CheckedProblems[],
) {
	const client = useQueryClient();
	const path = { workspaceSlug, itemId };
	const query = useQuery({
		...getFeedbackDeliveriesOptions({ path }),
		// The Work session decides after the review, so the plan has no end that this page could wait for.
		refetchInterval: ({ state }) => (state.status === "error" ? false : ACTIVE_POLL_MS),
	});
	// The passkey check of an admin who answers for somebody else's work.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const keep = async (plan: FeedbackDeliveries) => {
		// A read started before the request can still return the state before it.
		await client.cancelQueries({ queryKey: getFeedbackDeliveriesQueryKey({ path }) });
		client.setQueryData(getFeedbackDeliveriesQueryKey({ path }), plan);
	};
	const remove = useMutation({ ...removeFeedbackCommentMutation(), onSuccess: keep });
	const settle = useMutation({
		...settleFeedbackSendMutation(),
		onSuccess: keep,
		onError: (error) => {
			setChallenge(stepUpChallengeOf(error));
		},
	});
	const plan = query.isError && !problemKeepsLastRead(query.error) ? undefined : query.data;
	return {
		comments: plan ? workComments(plan, checks) : [],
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
		remove: {
			pending: remove.isPending ? remove.variables.path.sendKey : undefined,
			failed: remove.isError
				? {
						comment: remove.variables.path.sendKey,
						message: problemDetailOf(
							remove.error,
							"We could not ask for the removal of this comment. Try again.",
						),
					}
				: undefined,
			run: (sendKey: string) => remove.mutate({ path: { ...path, sendKey } }),
		},
		challenge,
		dismissChallenge: () => setChallenge(undefined),
	};
}
