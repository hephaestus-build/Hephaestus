import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	listHiddenContributorsOptions,
	listHiddenContributorsQueryKey,
	updatePublicActivityObjectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceHiddenPeopleState } from "@/areas/workspaces/people/HiddenContributors";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { problemDetailOf, problemIsRetryable } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useHiddenContributors(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const hiddenContributorsOptions = listHiddenContributorsOptions({ path });
	const hiddenContributors = useQuery(hiddenContributorsOptions);
	useQueryReadRefusal(
		hiddenContributorsOptions.queryKey,
		hiddenContributors.isError,
		hiddenContributors.error,
	);
	// Each write names, and refreshes, the workspace it was submitted for: the reply can arrive after
	// the admin has moved to another workspace.
	const showAgain = useMutation({
		...updatePublicActivityObjectionMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => {
			const workspace = { path: { workspaceSlug: submitted } };
			void queryClient.invalidateQueries({ queryKey: listHiddenContributorsQueryKey(workspace) });
			void invalidateWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
			toast.success("Shown in activity again", { description: `In workspace ${submitted}.` });
		},
		onError: (error, { path: { workspaceSlug: submitted } }) =>
			toast.error(problemDetailOf(error, "We could not show this person again. Try again."), {
				description: `In workspace ${submitted}.`,
			}),
	});
	// A failed background read keeps the last restoration controls only while it can be retried.
	const retained =
		hiddenContributors.isRefetchError && problemIsRetryable(hiddenContributors.error);
	const people = hiddenContributors.isSuccess || retained ? hiddenContributors.data : undefined;
	const hiddenPeopleState: WorkspaceHiddenPeopleState =
		people === undefined
			? panelState(hiddenContributors, (rows) => ({ status: "ready" as const, people: rows }))
			: {
					status: "ready" as const,
					people,
					refreshFailure: retained ? combineReadFailures([hiddenContributors]) : undefined,
				};

	return {
		state: hiddenPeopleState,
		restoring: showAgain.isPending ? showAgain.variables.path.userId : undefined,
		onShowAgain: (userId: number) =>
			showAgain.mutate({ path: { ...path, userId }, query: { hidden: false } }),
	};
}
