import { type ReactElement, type ReactNode, useId } from "react";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

/** A team project as its members see it: no role, no date and no former member. */
export interface TeamProjectPageView {
	name: string;
	members: readonly { displayName: string }[];
}

export interface TeamProjectPageProps {
	state: PanelState<{ team: TeamProjectPageView }>;
	/** Opens the workspace’s Teams page. */
	teamsLink: ReactElement;
	/** Opens the team's reviews, such as a router `Link`. */
	reviewsLink: ReactElement;
	/** The team's submitted work; see `SubmittedVersions`. */
	versions: ReactNode;
	/** The way out of the team; see `LeaveTeamProject`. */
	leave: ReactNode;
}

/** The page of one team project, for its current members: who is in it, what it submitted, its reviews, and the way out. */
export function TeamProjectPage({
	state,
	teamsLink,
	reviewsLink,
	versions,
	leave,
}: TeamProjectPageProps) {
	const ready = state.status === "ready";
	return (
		<PageLayout>
			<PageHeader
				back={<PageBackLink render={teamsLink}>Back to People</PageBackLink>}
				title={ready ? `Team ${state.team.name}` : "Team project"}
				description="Only the team’s current members read its reviews, discussions and decisions. Workspace admins see the team’s name and its members."
				actions={
					ready ? (
						<Button variant="outline" render={reviewsLink}>
							Open reviews
						</Button>
					) : undefined
				}
			/>
			{state.status === "loading" && <Skeleton className="h-32 w-full" />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load this team"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{ready && (
				<>
					<TeamMembers members={state.team.members} />
					{versions}
					{leave}
				</>
			)}
		</PageLayout>
	);
}

function TeamMembers({ members }: Pick<TeamProjectPageView, "members">) {
	const id = useId();
	return (
		<Section
			id={id}
			title={`${formatNumber(members.length)} ${members.length === 1 ? "member" : "members"}`}
		>
			{/* Names of other people, so page tools do not read them (ADR 0170 decision 4). */}
			<ul aria-labelledby={`${id}-title`} className="flex flex-col gap-1 text-sm" data-agent-hidden>
				{members.map((member, index) => (
					// Two members can share a name, and the server sends them in a fixed order.
					<li key={`${index}:${member.displayName}`} className="break-words">
						<bdi>{member.displayName}</bdi>
					</li>
				))}
			</ul>
		</Section>
	);
}
