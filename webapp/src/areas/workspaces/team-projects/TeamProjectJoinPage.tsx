import { Link } from "@tanstack/react-router";
import { useEffect, useId, useRef } from "react";

import type { TeamProjectDisclosure, TeamProjectJoinWorkspace } from "@/api/types.gen";
import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { PageLayout } from "@/components/layout/PageLayout";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";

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

// Keyed by the wire enum, so a value that the server adds or renames fails the type check here.
const DISCLOSURES: Record<TeamProjectDisclosure, string> = {
	JOINING_MAKES_YOU_A_WORKSPACE_MEMBER: "Joining makes you a member of the workspace as well.",
	TEAM_HISTORY_IS_SHARED: "You can read the team’s whole history, also from before you joined.",
	TEAM_AI_RULE:
		"The team AI rule sets the AI that reviews the team’s work. Joining asks you no question about AI.",
	PERSONAL_CONVERSATIONS_STAY_PRIVATE:
		"Your own conversations with Hephaestus stay private. Joining shares none of them.",
};

/**
 * The page that a team project join link opens. It shows where the link leads and what joining means,
 * and joins only when the person asks.
 */
export function TeamProjectJoinPage({ state }: TeamProjectJoinPageProps) {
	const id = useId();
	const heading = useRef<HTMLHeadingElement>(null);
	const previousStatus = useRef(state.status);
	// The Join button has focus when the outcome replaces the preview. Without this, focus falls back to the
	// document and a screen reader never reads the result.
	useEffect(() => {
		if (
			previousStatus.current === "preview" &&
			(state.status === "joined" || state.status === "refused" || state.status === "reopen")
		) {
			heading.current?.focus();
		}
		previousStatus.current = state.status;
	}, [state.status]);
	return (
		<PageLayout className="max-w-xl py-10">
			<HephaestusLogo className="h-8 w-auto" />
			<section
				aria-labelledby={`${id}-heading`}
				aria-busy={state.status === "loading"}
				className="space-y-4"
			>
				<h1 id={`${id}-heading`} ref={heading} tabIndex={-1} className="text-2xl font-semibold">
					{state.status === "joined" ? "You joined the team" : "Join a team project"}
				</h1>
				<Body state={state} />
			</section>
		</PageLayout>
	);
}

function Body({ state }: TeamProjectJoinPageProps) {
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
						This page does not hold the join link. Open the link that you got once more.
					</AlertDescription>
				</Alert>
			);
		}
		case "preview": {
			return <Preview {...state} />;
		}
		case "joined": {
			return (
				<div className="space-y-4">
					<TeamName team={state.team} />
					<p>You are a member of this team now.</p>
					<Facts team={state.team} />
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
							Open your team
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
							Open the workspace
						</Button>
					</div>
				</div>
			);
		}
	}
}

function Preview({
	team,
	pending = false,
	joinProblem,
	onJoin,
}: Extract<TeamProjectJoinState, { status: "preview" }>) {
	return (
		<div className="space-y-4">
			<TeamName team={team} />
			{/* After a join without an answer the person may be a member already, so this promise no longer holds. */}
			{joinProblem === undefined && <p>Nothing changes until you select Join.</p>}
			<Facts team={team} />
			<div className="space-y-1">
				<h2 className="font-medium">If you change your mind</h2>
				<ul className="list-disc space-y-1 pl-5 text-sm text-muted-foreground">
					<li>Turning off AI in your settings applies to your own conversations only.</li>
					<li>To stop taking part, leave the team.</li>
					<li>
						What you contributed before you leave stays with the team, except the notes that you
						added to versions.
					</li>
				</ul>
			</div>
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
								<p>
									Select Join to try again. If you joined already, joining again changes nothing.
								</p>
							)}
						</AlertDescription>
					</Alert>
				)}
			</div>
			<Button
				onClick={onJoin}
				pending={pending}
				data-agent-confirm={`Joins you to ${team.name} in ${team.workspace.name}.`}
			>
				{pending ? "Joining…" : "Join"}
			</Button>
		</div>
	);
}

function TeamName({ team }: { team: TeamProjectJoinView }) {
	return (
		<div>
			<p className="text-lg font-medium break-words">{team.name}</p>
			<p className="text-sm break-words text-muted-foreground">{team.workspace.name}</p>
		</div>
	);
}

function Facts({ team }: { team: TeamProjectJoinView }) {
	// A newer server can send a value that this client has no sentence for. It shows no line, not an empty one.
	const disclosures = team.disclosures.filter((disclosure) =>
		Object.hasOwn(DISCLOSURES, disclosure),
	);
	if (disclosures.length === 0) {
		return null;
	}
	return (
		<div className="space-y-1">
			<h2 className="font-medium">As a member of the team</h2>
			<ul className="list-disc space-y-1 pl-5 text-sm text-muted-foreground">
				{disclosures.map((disclosure) => (
					<li key={disclosure}>{DISCLOSURES[disclosure]}</li>
				))}
			</ul>
		</div>
	);
}
