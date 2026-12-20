import type { ReactElement } from "react";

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
}

/** The team projects that the reader is in. It shows nothing to a reader who is in none. */
export function YourTeamProjects({ state, teamLink }: YourTeamProjectsProps) {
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
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-5 w-1/3" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load your team projects"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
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
