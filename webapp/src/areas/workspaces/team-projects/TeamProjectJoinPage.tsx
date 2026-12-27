import { Link } from "@tanstack/react-router";
import { type RefCallback, useRef } from "react";

import type { TeamProjectDisclosure, TeamProjectJoinWorkspace } from "@/api/types.gen";
import { ApprovalPage } from "@/components/patterns/page/ApprovalPage";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

/** The team project that a join link leads to, as the server answers its preview or the join. */
export interface TeamProjectJoinView {
	teamId: string;
	name: string;
	workspace: TeamProjectJoinWorkspace;
	disclosures: TeamProjectDisclosure[];
}

/**
 * What a join that did not end in a joined person says. `rejected`: the server answered that it did not join the
 * person, such as another change at the same time. `unconfirmed`: no answer arrived, or the server failed, so the
 * person may be a member already. Joining again changes nothing in that case, and the page says so.
 */
export interface TeamProjectJoinProblem {
	kind: "rejected" | "unconfirmed";
	message: string;
}

/**
 * `refused` is a link that the server answered with a refusal: an unknown, expired or revoked token, or a team
 * that the person cannot join. The page says the same thing for each, so it never tells whether the
 * team or the workspace exists.
 * `reopen` is a tab that holds no usable token for this arrival: none was stored, it outlived its lifetime, a newer
 * link replaced it, or the join record belongs to another account. The link itself may still work, so the page
 * claims nothing about it and asks for the link again.
 */
export type TeamProjectJoinState =
	| { status: "loading" }
	| { status: "error"; message: string; onRetry: () => void }
	| { status: "refused" }
	| { status: "reopen" }
	| {
			status: "preview";
			team: TeamProjectJoinView;
			pending?: boolean;
			/** Why the last join did not end in a joined person, when trying again can help. */
			joinProblem?: TeamProjectJoinProblem;
			onJoin: () => void;
	  }
	| { status: "joined"; team: TeamProjectJoinView };

export interface TeamProjectJoinPageProps {
	state: TeamProjectJoinState;
}

const DISCLOSURES: Record<TeamProjectDisclosure, string> = {
	JOINING_MAKES_YOU_A_WORKSPACE_MEMBER: "You’ll also join this workspace.",
	TEAM_HISTORY_IS_SHARED:
		"You can read the team’s full history, including work from before you joined.",
	TEAM_AI_RULE:
		"The workspace chooses the AI that reviews the team’s work. Your personal AI settings do not apply.",
	PERSONAL_CONVERSATIONS_STAY_PRIVATE: "Your personal conversations with Hephaestus stay private.",
};

/**
 * The page that a team project join link opens. It shows where the link leads and what joining means,
 * and joins only when the person asks.
 */
export function TeamProjectJoinPage({ state }: TeamProjectJoinPageProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const focusResult = useFocusOnLeave(heading);
	return (
		<ApprovalPage
			title={state.status === "joined" ? "You joined the team" : "Join a team project"}
			loading={state.status === "loading"}
			headingRef={heading}
		>
			{state.status === "preview" ? (
				<Preview {...state} ref={focusResult} />
			) : (
				<Body state={state} />
			)}
		</ApprovalPage>
	);
}

function Body({ state }: { state: Exclude<TeamProjectJoinState, { status: "preview" }> }) {
	switch (state.status) {
		case "loading": {
			return <Skeleton className="h-64 w-full" />;
		}
		case "error": {
			return (
				<Alert variant="destructive">
					<AlertTitle>We could not open this link</AlertTitle>
					<AlertDescription>
						<p>{state.message}</p>
						<Button variant="outline" className="mt-2" onClick={state.onRetry}>
							Retry
						</Button>
					</AlertDescription>
				</Alert>
			);
		}
		case "refused": {
			return (
				<Alert>
					<AlertTitle>This link does not work</AlertTitle>
					<AlertDescription>Ask the person who sent it for a new link.</AlertDescription>
				</Alert>
			);
		}
		case "reopen": {
			return (
				<Alert>
					<AlertTitle>Open the link again</AlertTitle>
					<AlertDescription>
						Return to the original message and open the full link.
					</AlertDescription>
				</Alert>
			);
		}
		case "joined": {
			return (
				<div className="space-y-4">
					<ProjectDetails team={state.team} joined />
					<div className="flex flex-wrap gap-2">
						<Button
							render={
								<Link
									to="/w/$workspaceSlug/team-projects/$teamProjectId"
									params={{
										workspaceSlug: state.team.workspace.slug,
										teamProjectId: state.team.teamId,
									}}
								/>
							}
						>
							Open team project
						</Button>
						<Button
							variant="outline"
							render={
								<Link
									to="/w/$workspaceSlug"
									params={{ workspaceSlug: state.team.workspace.slug }}
								/>
							}
						>
							Open workspace
						</Button>
					</div>
				</div>
			);
		}
	}
}

function Preview({
	ref,
	team,
	pending = false,
	joinProblem,
	onJoin,
}: Extract<TeamProjectJoinState, { status: "preview" }> & { ref: RefCallback<HTMLElement> }) {
	return (
		<div className="space-y-4">
			<ProjectDetails team={team} />
			<p className="text-sm text-muted-foreground">
				You can leave the team later. Your contributions stay with the team, except for your notes
				on submitted versions.
			</p>
			{/* The one announcer of a failed join: it exists before a message lands in it. */}
			<div aria-live="polite" aria-atomic="true">
				{joinProblem !== undefined && !pending && (
					<Alert role="none" variant="destructive">
						<AlertTitle>
							{joinProblem.kind === "rejected"
								? "You did not join"
								: "We could not confirm that you joined"}
						</AlertTitle>
						<AlertDescription>
							<p>{joinProblem.message}</p>
							{joinProblem.kind === "unconfirmed" && (
								<p>You can safely try again. You’ll only join once.</p>
							)}
						</AlertDescription>
					</Alert>
				)}
			</div>
			<Button
				ref={ref}
				onClick={onJoin}
				pending={pending}
				data-agent-confirm={
					team.disclosures.includes("JOINING_MAKES_YOU_A_WORKSPACE_MEMBER")
						? "Join this team project and its workspace."
						: "Join this team project."
				}
			>
				{pending ? "Joining…" : "Join team project"}
			</Button>
		</div>
	);
}

function ProjectDetails({ team, joined = false }: { team: TeamProjectJoinView; joined?: boolean }) {
	// Keep known facts if a newer server adds a disclosure this client cannot display yet.
	const disclosures = team.disclosures.filter((key) => Object.hasOwn(DISCLOSURES, key));
	return (
		<>
			<DescriptionList variant="compact">
				<DescriptionListRow label="Team project">
					<bdi data-agent-hidden>{team.name}</bdi>
				</DescriptionListRow>
				<DescriptionListRow label="Workspace">{team.workspace.name}</DescriptionListRow>
			</DescriptionList>
			{disclosures.length > 0 && (
				<div className="space-y-2">
					<h2 className="font-medium">Team access</h2>
					<ul className="list-disc space-y-1.5 ps-5 text-sm">
						{disclosures.map((key) => (
							<li key={key}>
								{joined && key === "JOINING_MAKES_YOU_A_WORKSPACE_MEMBER"
									? "You also joined this workspace."
									: DISCLOSURES[key]}
							</li>
						))}
					</ul>
				</div>
			)}
		</>
	);
}
