import type { ReactElement, ReactNode } from "react";

import { HIT_AREA_24 } from "@/components/common/focus";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";

export interface OwnTeamProject {
	id: string;
	name: string;
}

export interface YourTeamProjectsProps {
	state: PanelState<{ teams: readonly OwnTeamProject[] }>;
	/** Opens the page of one team, such as a router `Link`. */
	teamLink: (team: OwnTeamProject) => ReactElement;
	/** Only while the team mentor is off, when no team page opens: the way out of one team, see `LeaveTeamProject`. */
	leaveWhileOff?: (team: OwnTeamProject) => ReactNode;
}

/** The team projects that the reader is in. It shows nothing to a reader who is in none. */
export function YourTeamProjects({ state, teamLink, leaveWhileOff }: YourTeamProjectsProps) {
	if (state.status === "ready" && state.teams.length === 0) {
		return null;
	}
	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2>Your team projects</h2>
				</CardTitle>
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				{state.status === "loading" && <Skeleton className="h-5 w-1/3" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load your team projects"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && leaveWhileOff !== undefined && (
					<>
						<p className="text-sm text-muted-foreground">
							This workspace turned its team mentor off, so you cannot open a team project now. You
							can still leave one.
						</p>
						<ul aria-label="Your team projects" className="flex flex-col gap-3 text-sm">
							{state.teams.map((team) => (
								<li key={team.id} className="flex min-w-0 flex-col gap-2 break-words">
									<span>
										Team <bdi>{team.name}</bdi>
									</span>
									{leaveWhileOff(team)}
								</li>
							))}
						</ul>
					</>
				)}
				{state.status === "ready" && leaveWhileOff === undefined && (
					<ul aria-label="Your team projects" className="flex flex-col gap-2 text-sm">
						{state.teams.map((team) => (
							<li key={team.id} className="min-w-0 break-words">
								<InlineLink render={teamLink(team)} className={HIT_AREA_24}>
									Team <bdi>{team.name}</bdi>
								</InlineLink>
							</li>
						))}
					</ul>
				)}
			</CardContent>
		</Card>
	);
}
