import type { QueryClient } from "@tanstack/react-query";

import { listGoalsQueryKey, listWorkspaceGoalsQueryKey } from "@/api/@tanstack/react-query.gen";
import type { Goal } from "@/api/types.gen";

/** A change of a goal answers with every goal of the person. A change of its words or state moves it into no other workspace. */
export function showChangedGoal(queryClient: QueryClient, workspaceSlug: string, all: Goal[]) {
	queryClient.setQueryData(listGoalsQueryKey(), all);
	queryClient.setQueryData<Goal[]>(
		listWorkspaceGoalsQueryKey({ path: { workspaceSlug } }),
		(shown) => shown?.flatMap((goal) => all.find(({ id }) => id === goal.id) ?? []),
	);
}
