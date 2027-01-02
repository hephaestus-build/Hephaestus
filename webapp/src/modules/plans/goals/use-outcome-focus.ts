import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	addWorkspaceGoalMutation,
	listGoalsQueryKey,
	listWorkspaceGoalsOptions,
	listWorkspaceGoalsQueryKey,
	saveGoalMutation,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { showChangedGoal } from "./goals-cache";

/** The outcomes that the reader works on. Only the reader sees them. */
export function useOutcomeFocus(workspaceSlug: string) {
	const path = { workspaceSlug };
	const queryClient = useQueryClient();
	const queryKey = listWorkspaceGoalsQueryKey({ path });
	const goals = useQuery(listWorkspaceGoalsOptions({ path }));
	const inFocus = new Map(
		(goals.data ?? []).flatMap((goal) =>
			goal.state === "ACTIVE" && goal.outcome !== undefined ? [[goal.outcome.key, goal]] : [],
		),
	);
	const refused = (title: string) => async (error: unknown) => {
		await queryClient.invalidateQueries({ queryKey });
		toast.error(title, { description: problemDetailOf(error) });
	};
	const add = useMutation({
		...addWorkspaceGoalMutation(),
		onSuccess: (answer) => {
			queryClient.setQueryData(queryKey, answer);
			// The page of the account lists the same goals.
			void queryClient.invalidateQueries({ queryKey: listGoalsQueryKey() });
		},
		onError: refused("We could not add this to your focus"),
	});
	const remove = useMutation({
		...saveGoalMutation(),
		onSuccess: (all) => showChangedGoal(queryClient, workspaceSlug, all),
		onError: refused("We could not remove this from your focus"),
	});
	return {
		inFocus,
		/** Without an answer nobody knows what is in focus, so no control can say what it does. */
		isKnown: goals.data !== undefined,
		pending: add.isPending || remove.isPending,
		onToggle: (outcome: string) => {
			const goal = inFocus.get(outcome);
			if (goal === undefined) {
				add.mutate({ path, body: { outcome } });
			} else {
				remove.mutate({
					path: { id: goal.id },
					body: { revision: goal.revision, state: "ENDED" },
				});
			}
		},
	};
}
