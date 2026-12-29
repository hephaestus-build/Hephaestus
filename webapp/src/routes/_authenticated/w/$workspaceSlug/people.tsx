import { useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useEffect } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { getAllTeamsOptions } from "@/api/@tanstack/react-query.gen";
import { TeamsPage, type TeamsPageProps } from "@/areas/workspaces/teams/TeamsPage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { queryLoadState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	head: pageHead(PAGE_LABELS.teams),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loader: ({ context, params }) => {
		if (context.workspace) {
			prefetchPageRead(
				context.queryClient,
				getAllTeamsOptions({ path: { workspaceSlug: params.workspaceSlug } }),
			);
		}
	},
	component: TeamsContainer,
});

function TeamsContainer() {
	const { workspaceSlug } = useActiveWorkspaceSlug();
	const queryClient = useQueryClient();
	const options = getAllTeamsOptions({ path: { workspaceSlug: workspaceSlug ?? "" } });
	const teamsQuery = useQuery({
		...options,
		enabled: Boolean(workspaceSlug),
	});

	useEffect(() => {
		if (
			teamsQuery.isError &&
			teamsQuery.data !== undefined &&
			!problemIsRetryable(teamsQuery.error)
		) {
			// A later connection failure must not restore teams from before an access refusal.
			void queryClient.resetQueries({ queryKey: options.queryKey, exact: true });
		}
	}, [queryClient, options.queryKey, teamsQuery.isError, teamsQuery.error, teamsQuery.data]);

	if (!hasText(workspaceSlug)) {
		return <NoWorkspaceContainer />;
	}

	// A refresh that failed and may pass on retry keeps the teams on screen; anything else is the read's state.
	const state: TeamsPageProps["state"] =
		teamsQuery.isError && teamsQuery.data !== undefined && problemIsRetryable(teamsQuery.error)
			? {
					status: "ready",
					refresh: {
						error: teamsQuery.error,
						pending: teamsQuery.isFetching,
						onRetry: () => {
							void teamsQuery.refetch();
						},
					},
				}
			: queryLoadState(teamsQuery);

	return <TeamsPage teams={teamsQuery.data ?? []} state={state} />;
}
