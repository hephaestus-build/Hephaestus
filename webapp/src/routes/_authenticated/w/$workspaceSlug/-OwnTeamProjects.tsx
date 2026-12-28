import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { getWorkspaceOptions, listMyTeamProjectsOptions } from "@/api/@tanstack/react-query.gen";
import { useLeaveTeamProject } from "@/areas/workspaces/hooks/use-leave-team-project";
import { panelState } from "@/lib/panel-state";

import { LeaveTeamProject } from "@/areas/workspaces/team-projects/LeaveTeamProject";
import {
	type OwnTeamProject,
	YourTeamProjects,
} from "@/areas/workspaces/team-projects/YourTeamProjects";

/** While the team mentor is off, the reader can open none of their team projects, but can still leave one. */
export function OwnTeamProjects({ workspaceSlug }: { workspaceSlug: string }) {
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
