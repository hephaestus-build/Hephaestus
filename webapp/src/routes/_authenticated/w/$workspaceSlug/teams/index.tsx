import { useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	getAllTeamsOptions,
	getWorkspaceOptions,
	listMyTeamProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { YourTeamProjects } from "@/areas/workspaces/team-projects/YourTeamProjects";
import { TeamsPage, type TeamsPageProps } from "@/areas/workspaces/teams/TeamsPage";
import { panelState, queryLoadState } from "@/components/common/panel-state";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/teams/")({
	head: pageHead("Teams"),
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
			!queryErrorIsRetryable(teamsQuery.error)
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
		teamsQuery.isError && teamsQuery.data !== undefined && queryErrorIsRetryable(teamsQuery.error)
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

	return (
		<TeamsPage
			yourTeamProjects={<OwnTeamProjects workspaceSlug={workspaceSlug} />}
			teams={teamsQuery.data ?? []}
			state={state}
		/>
	);
}

/** Reads nothing while the team mentor is off, because the workspace then has no team projects to open. */
function OwnTeamProjects({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const workspace = useQuery(getWorkspaceOptions({ path }));
	const mentorOn = workspace.data?.teamMentorEnabled === true;
	const own = useQuery({ ...listMyTeamProjectsOptions({ path }), enabled: mentorOn });
	if (!mentorOn) {
		return null;
	}
	return (
		<YourTeamProjects
			state={panelState(own, (teams) => ({ status: "ready" as const, teams }))}
			teamLink={(team) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId"
					params={{ workspaceSlug, teamProjectId: team.id }}
				/>
			)}
		/>
	);
}
