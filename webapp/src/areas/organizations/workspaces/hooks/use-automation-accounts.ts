import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";

import {
	listPeopleInfiniteOptions,
	updatePersonAccountMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	AutomationAccount,
	WorkspaceAutomationAccountsState,
} from "@/areas/organizations/workspaces/admin/settings/WorkspaceAutomationAccountsSettings";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The accounts that an admin marked as automation, and the way to count one as a person again. */
export function useAutomationAccounts(workspaceSlug: string | undefined) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug: workspaceSlug ?? "" };
	const options = {
		...listPeopleInfiniteOptions({ path, query: { automated: true, size: 50 } }),
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	};
	const query = useInfiniteQuery({ ...options, enabled: workspaceSlug !== undefined });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state: WorkspaceAutomationAccountsState = infiniteListState(
		query,
		(pages) => ({
			accounts: pages.flatMap((page) =>
				page.content.flatMap((person) =>
					person.accounts
						// An admin can take back only the mark that an admin set.
						.filter((account) => account.automatedBy === "ADMIN")
						.map(({ key, reference }) => ({
							personKey: person.key,
							accountKey: key,
							reference,
						})),
				),
			),
		}),
		usePausedNextPage(options.queryKey, query.fetchStatus),
	);

	// The server's list holds the accounts that a tool names too, so a page can have no row for this
	// one. Read on until there is one or the list ends.
	const readOn =
		state.status === "ready" &&
		state.accounts.length === 0 &&
		query.hasNextPage &&
		!query.isFetching &&
		!query.isFetchNextPageError;
	const { fetchNextPage } = query;
	useEffect(() => {
		if (readOn) {
			void fetchNextPage({ cancelRefetch: false });
		}
	}, [readOn, fetchNextPage]);

	// Each write names, and refreshes, the workspace it was submitted for: the reply can arrive after
	// the admin has moved to another workspace.
	const restore = useMutation({
		...updatePersonAccountMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => {
			void invalidateWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
			toast.success("Counted as a person again", { description: `In workspace ${submitted}.` });
		},
		onError: (error, { path: { workspaceSlug: submitted } }) => {
			const gone = problemStatusOf(error) === 404;
			toast.error(
				gone
					? "You can no longer see this account"
					: problemDetailOf(error, "We could not count this account as a person. Try again."),
				{ description: `Nothing changed in workspace ${submitted}.` },
			);
			void invalidateWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
		},
	});

	return {
		state,
		restoring: restore.isPending ? restore.variables.path.accountKey : undefined,
		onCountAsPerson: ({ personKey, accountKey }: AutomationAccount) =>
			restore.mutate({
				path: { ...path, personKey, accountKey },
				body: { automated: false },
			}),
	};
}
