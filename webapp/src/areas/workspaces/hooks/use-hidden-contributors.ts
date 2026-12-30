import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	listHiddenContributorsOptions,
	listHiddenContributorsQueryKey,
	updatePublicActivityObjectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceHiddenPeopleState } from "@/areas/workspaces/admin/settings/WorkspaceHiddenPeopleSettings";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { retainedRead, retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The people without a membership whom an admin hid from Work, and the way to show one again. */
export function useHiddenContributors(workspaceSlug: string | undefined) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug: workspaceSlug ?? "" };
	const options = listHiddenContributorsOptions({ path });
	const query = useQuery({ ...options, enabled: workspaceSlug !== undefined });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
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
	const contributors = retainedRead(query);
	const state: WorkspaceHiddenPeopleState =
		contributors.data === undefined
			? panelState(query, (people) => ({ status: "ready" as const, people }))
			: {
					status: "ready" as const,
					people: contributors.data,
					refreshFailure: retainedReadFailure(contributors.state),
				};

	return {
		state,
		restoring: showAgain.isPending ? showAgain.variables.path.userId : undefined,
		onShowAgain: (userId: number) =>
			showAgain.mutate({ path: { ...path, userId }, query: { hidden: false } }),
	};
}
