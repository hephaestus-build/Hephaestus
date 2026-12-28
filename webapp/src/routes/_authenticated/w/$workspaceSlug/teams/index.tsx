import { useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useEffect } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import {
	getAllTeamsOptions,
	getWorkspaceOptions,
	listMyTeamProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { useLeaveTeamProject } from "@/areas/workspaces/hooks/use-leave-team-project";
import { LeaveTeamProject } from "@/areas/workspaces/team-projects/LeaveTeamProject";
import {
	type OwnTeamProject,
	YourTeamProjects,
} from "@/areas/workspaces/team-projects/YourTeamProjects";
import { TeamsPage, type TeamsPageProps } from "@/areas/workspaces/teams/TeamsPage";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pageHead } from "@/lib/page-title";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/teams/")({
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

	return (
		<TeamsPage
			yourTeamProjects={<OwnTeamProjects workspaceSlug={workspaceSlug} />}
			teams={teamsQuery.data ?? []}
			state={state}
		/>
	);
}

/** While the team mentor is off, the reader can open none of their team projects, but can still leave one. */
function OwnTeamProjects({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const workspace = useQuery(getWorkspaceOptions({ path }));
	const own = useQuery(listMyTeamProjectsOptions({ path }));
	if (workspace.data === undefined) {
		return null;
	}
	const mentorOn = workspace.data.teamMentorEnabled;
	// Most people are in no team, so a page without the team mentor shows no placeholder for this list.
	if (!mentorOn && own.isPending) {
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
			leaveWhileOff={
				mentorOn
					? undefined
					: (team) => <LeaveOwnTeamProject workspaceSlug={workspaceSlug} team={team} />
			}
		/>
	);
}

function LeaveOwnTeamProject({
	workspaceSlug,
	team,
}: {
	workspaceSlug: string;
	team: OwnTeamProject;
}) {
	const leave = useLeaveTeamProject(workspaceSlug, team);
	return (
		<LeaveTeamProject
			teamName={team.name}
			label={`Leave Team ${team.name}`}
			pending={leave.pending}
			error={leave.error}
			onLeave={leave.send}
		/>
	);
}
