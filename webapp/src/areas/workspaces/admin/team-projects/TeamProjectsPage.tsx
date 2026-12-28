import { UsersIcon } from "lucide-react";
import { type ReactNode, type SubmitEvent, useState } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import type { TeamProjectPerson, TeamProjectRow, TeamReviewPractice } from "./team-projects";
import { TeamProjectCard, type TeamProjectCardProps } from "./TeamProjectCard";

/** A read that has no teams to show yet. */
type TeamProjectsUnread =
	| { status: "loading"; rows: number }
	| { status: "error"; error: unknown; pending: boolean; onRetry?: () => void };

export type TeamProjectsState =
	| TeamProjectsUnread
	/** The team mentor is off. Nobody can use the teams from before, but an admin can still take access to them away. */
	| {
			status: "off";
			list: TeamProjectsUnread | { status: "ready"; teams: readonly TeamProjectRow[] };
	  }
	| {
			status: "ready";
			teams: readonly TeamProjectRow[];
			/** Every current workspace member, the only people a team can draw from. */
			workspaceMembers: readonly TeamProjectPerson[];
			/** Every practice in use, to name each review setup's practices and show who reviews them. */
			practices: readonly TeamReviewPractice[];
	  };

/** The workspace's team mentor switch, as saved. */
export interface TeamMentorSetting {
	enabled: boolean;
	/** A change is being saved. */
	pending: boolean;
	onChange: (enabled: boolean) => void;
}

export interface TeamProjectsPageProps extends Pick<
	TeamProjectCardProps,
	"onAddMember" | "onRemoveMember" | "onRemoveTeam" | "onOfferSetup" | "onWithdrawSetup"
> {
	state: TeamProjectsState;
	/** Absent while the workspace's setting is not known yet. */
	mentor?: TeamMentorSetting;
	/** The join link of one team; see `TeamProjectJoinLink`. */
	joinLink?: (team: TeamProjectRow) => ReactNode;
	onCreate: (name: string) => void;
	creating?: boolean;
	/** The teams whose change is in flight. */
	pendingTeamIds?: ReadonlySet<string>;
	/** The teams whose last change was not saved. */
	failedTeamIds?: ReadonlySet<string>;
}

function CreateTeamProject({
	onCreate,
	creating,
}: Pick<TeamProjectsPageProps, "onCreate" | "creating">) {
	const [name, setName] = useState("");
	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (hasText(name.trim())) {
			onCreate(name.trim());
			setName("");
		}
	}
	return (
		<form onSubmit={submit} className="flex flex-wrap items-end gap-2">
			<Field className="w-full sm:w-64">
				<FieldLabel>Team project name</FieldLabel>
				<Input value={name} onChange={(event) => setName(event.target.value)} />
			</Field>
			<Button
				type="submit"
				pending={creating}
				disabled={!hasText(name.trim())}
				data-agent-confirm="Creates a team project with this name in this workspace."
			>
				{creating === true ? "Creating…" : "Create team project"}
			</Button>
		</form>
	);
}

function TeamMentorSwitch({ enabled, pending, onChange }: TeamMentorSetting) {
	return (
		<Field orientation="horizontal" className="rounded-lg border p-4">
			<FieldContent>
				<FieldLabel>Team mentor</FieldLabel>
				<FieldDescription>
					While it is on, an AI model can read the work that a team submits, and you can create team
					projects here.
				</FieldDescription>
			</FieldContent>
			<Switch
				checked={enabled}
				disabled={pending}
				// It decides whether an AI model reads team work, so page tools cannot reach it (ADR 0170
				// decision 4). The sentence still says what it saves (decision 3).
				data-agent-hidden
				data-agent-confirm="Turns the team mentor on or off in this workspace. While it is on, an AI model can read the work that a team submits."
				// The switch shows the saved value, so it refuses the change and asks for it instead.
				onCheckedChange={(checked, details) => {
					details.cancel();
					onChange(checked);
				}}
			/>
		</Field>
	);
}

/**
 * The workspace admin's team projects: turn the team mentor on or off, create a team project, and add or remove its
 * members from the current workspace members. The admin sees each team and its members, never its content, and the
 * page says so.
 */
export function TeamProjectsPage({
	state,
	mentor,
	onCreate,
	creating = false,
	onAddMember,
	onRemoveMember,
	onRemoveTeam,
	onOfferSetup,
	onWithdrawSetup,
	joinLink,
	pendingTeamIds,
	failedTeamIds,
}: TeamProjectsPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["team-projects"]}
				description="Only a team’s current members read its discussion, decisions and reviewed versions. Workspace admins see each team and its members."
			/>
			{mentor !== undefined && <TeamMentorSwitch {...mentor} />}
			{state.status === "ready" && (
				<>
					<p className="text-sm text-muted-foreground">
						A member you remove loses access to the team at once.
					</p>
					<CreateTeamProject onCreate={onCreate} creating={creating} />
				</>
			)}
			<TeamProjectsBody
				state={state}
				onAddMember={onAddMember}
				onRemoveMember={onRemoveMember}
				onRemoveTeam={onRemoveTeam}
				onOfferSetup={onOfferSetup}
				onWithdrawSetup={onWithdrawSetup}
				joinLink={joinLink}
				pendingTeamIds={pendingTeamIds}
				failedTeamIds={failedTeamIds}
			/>
		</PageLayout>
	);
}

function UnreadTeamProjects({ state }: { state: TeamProjectsUnread }) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="Team projects could not load"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	return (
		<ul aria-hidden className="flex flex-col gap-3">
			{Array.from({ length: state.rows }, (_, index) => (
				<li key={index}>
					<Skeleton className="h-32 w-full" />
				</li>
			))}
		</ul>
	);
}

function TeamProjectsBody({
	state,
	onAddMember,
	onRemoveMember,
	onRemoveTeam,
	onOfferSetup,
	onWithdrawSetup,
	joinLink,
	pendingTeamIds,
	failedTeamIds,
}: Omit<TeamProjectsPageProps, "onCreate" | "creating">) {
	switch (state.status) {
		case "loading":
		case "error": {
			return <UnreadTeamProjects state={state} />;
		}
		case "off": {
			const { list } = state;
			return (
				<>
					<EmptyState
						icon={<UsersIcon />}
						title="The team mentor is off"
						headingLevel={2}
						description={
							list.status === "ready" && list.teams.length > 0
								? "Members cannot open these team projects now. You can still remove a member, a join link or a team project."
								: "Turn on the team mentor to create team projects and add their members."
						}
					/>
					{list.status === "ready" ? (
						<ul className="flex flex-col gap-3">
							{list.teams.map((team) => (
								<li key={team.id}>
									<TeamProjectCard
										mentorOff
										team={team}
										candidates={[]}
										onAddMember={onAddMember}
										onRemoveMember={onRemoveMember}
										onRemoveTeam={onRemoveTeam}
										practices={[]}
										onOfferSetup={onOfferSetup}
										onWithdrawSetup={onWithdrawSetup}
										joinLink={joinLink?.(team)}
										pending={pendingTeamIds?.has(team.id) === true}
										writeError={failedTeamIds?.has(team.id) === true}
									/>
								</li>
							))}
						</ul>
					) : (
						<UnreadTeamProjects state={list} />
					)}
				</>
			);
		}
		case "ready": {
			if (state.teams.length === 0) {
				return (
					<EmptyState
						icon={<UsersIcon />}
						title="No team projects yet"
						headingLevel={2}
						description="Create a team project, then add its members from this workspace."
					/>
				);
			}
			return (
				<ul className="flex flex-col gap-3">
					{state.teams.map((team) => {
						const inTeam = new Set(team.members.map((member) => member.accountId));
						return (
							<li key={team.id}>
								<TeamProjectCard
									team={team}
									candidates={state.workspaceMembers.filter(
										(person) => !inTeam.has(person.accountId),
									)}
									onAddMember={onAddMember}
									onRemoveMember={onRemoveMember}
									onRemoveTeam={onRemoveTeam}
									practices={state.practices}
									onOfferSetup={onOfferSetup}
									onWithdrawSetup={onWithdrawSetup}
									joinLink={joinLink?.(team)}
									pending={pendingTeamIds?.has(team.id) === true}
									writeError={failedTeamIds?.has(team.id) === true}
								/>
							</li>
						);
					})}
				</ul>
			);
		}
	}
}
