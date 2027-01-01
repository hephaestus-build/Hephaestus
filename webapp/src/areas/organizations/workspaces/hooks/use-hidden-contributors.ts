import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";

import { listPeopleInfiniteOptions, updatePersonMutation } from "@/api/@tanstack/react-query.gen";
import type { WorkspaceHiddenPeopleState } from "@/areas/organizations/workspaces/admin/settings/WorkspaceHiddenPeopleSettings";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The people without a membership whom an admin hid from Work, and the way to show one again. */
export function useHiddenContributors(workspaceSlug: string | undefined) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug: workspaceSlug ?? "" };
	const options = {
		// A hidden member is shown again under Members, so only people with no membership come here.
		...listPeopleInfiniteOptions({ path, query: { hidden: true, member: false, size: 50 } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const query = useInfiniteQuery({ ...options, enabled: workspaceSlug !== undefined });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	// Each write names, and refreshes, the workspace it was submitted for: the reply can arrive after
	// the admin has moved to another workspace.
	const shownAgain = (submitted: string) => {
		// The list of people is among these reads, so the person's other rows leave with this one.
		void invalidateWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
		toast.success("Shown in activity again", { description: `In workspace ${submitted}.` });
	};
	const showAgain = useMutation({
		...updatePersonMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => shownAgain(submitted),
		onError: (error, { path: { workspaceSlug: submitted } }) => {
			// Somebody who is in no list once they are shown answers 404: another admin was first.
			if (problemStatusOf(error) === 404) {
				shownAgain(submitted);
				return;
			}
			toast.error(problemDetailOf(error, "We could not show this person again. Try again."), {
				description: `In workspace ${submitted}.`,
			});
		},
	});

	const state: WorkspaceHiddenPeopleState = infiniteListState(
		query,
		(pages) => ({ people: pages.flatMap((page) => page.content) }),
		usePausedNextPage(options.queryKey, query.fetchStatus),
	);

	return {
		state,
		restoring: showAgain.isPending ? showAgain.variables.path.personKey : undefined,
		onShowAgain: (personKey: string) =>
			showAgain.mutate({ path: { ...path, personKey }, body: { hidden: false } }),
	};
}
