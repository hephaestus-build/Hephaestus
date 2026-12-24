import { type ReactNode, useState } from "react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { getInitials } from "@/lib/avatar";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

import {
	personLabel,
	type TeamProjectPerson,
	type TeamProjectRow,
	type TeamReviewPractice,
} from "./team-projects";
import { TeamReviewSetup } from "./TeamReviewSetup";

export interface TeamProjectCardProps {
	team: TeamProjectRow;
	/** Current workspace members who are not in this team yet. */
	candidates: readonly TeamProjectPerson[];
	onAddMember: (team: TeamProjectRow, accountId: number) => void;
	/** Asks before the removal; see `RemoveTeamMemberDialog`. */
	onRemoveMember: (team: TeamProjectRow, member: TeamProjectPerson) => void;
	/** Asks before the team is removed; see `RemoveTeamProjectDialog`. */
	onRemoveTeam: (team: TeamProjectRow) => void;
	/** Every active practice, to name the practices of the team's review setup. */
	practices: readonly TeamReviewPractice[];
	/** Opens the offer of a review setup; see `OfferReviewSetupDialog`. */
	onOfferSetup: (team: TeamProjectRow) => void;
	/** Asks before the setup is withdrawn; see `WithdrawReviewSetupDialog`. */
	onWithdrawSetup: (team: TeamProjectRow) => void;
	/** The team mentor is off, so the card only takes access away: it adds no member and offers no review setup. */
	mentorOff?: boolean;
	/** The team's join link; see `TeamProjectJoinLink`. */
	joinLink?: ReactNode;
	/** A change to this team is in flight. */
	pending?: boolean;
	/** The last change to this team was not saved. */
	writeError?: boolean;
}

/**
 * One team project on the staff screen: its members, adding or removing a member, its join link, its review setup,
 * and removing the team. A change that was not saved says so here, on the team it concerns.
 */
export function TeamProjectCard({
	team,
	candidates,
	onAddMember,
	onRemoveMember,
	onRemoveTeam,
	practices,
	onOfferSetup,
	onWithdrawSetup,
	mentorOff = false,
	joinLink,
	pending = false,
	writeError = false,
}: TeamProjectCardProps) {
	// The select only holds the choice: UI SDK selects a typed match on a closed select, so a keystroke must never add.
	const [chosen, setChosen] = useState<string | null>(null);
	const items = candidates.map((person) => ({
		value: String(person.accountId),
		label: personLabel(person),
	}));
	return (
		<article aria-label={`Team ${team.name}`} className="flex flex-col gap-3 rounded-lg border p-4">
			<div className="flex flex-wrap items-baseline justify-between gap-2">
				<h2 className="text-base font-semibold">
					Team <bdi>{team.name}</bdi>
				</h2>
				<p className="text-sm text-muted-foreground">
					{formatNumber(team.members.length)} {team.members.length === 1 ? "member" : "members"}
				</p>
			</div>
			{writeError && (
				<Alert variant="destructive">
					<AlertDescription>
						Your last change to this team was not saved. Try again.
					</AlertDescription>
				</Alert>
			)}
			{team.members.length === 0 ? (
				<p className="text-sm text-muted-foreground">
					{mentorOff ? "No members." : "No members yet. Add one below."}
				</p>
			) : (
				// Names of other people, and controls that grant or take back access to the team (ADR 0170 decision 4).
				<ul
					aria-label={`Members of Team ${team.name}`}
					className="flex flex-col gap-2"
					data-agent-hidden
				>
					{team.members.map((member) => (
						<li key={member.accountId} className="flex items-center gap-2 text-sm">
							<Avatar className="size-6">
								{hasText(member.avatarUrl) && <AvatarImage src={member.avatarUrl} alt="" />}
								<AvatarFallback>{getInitials(member.displayName)}</AvatarFallback>
							</Avatar>
							<bdi className="min-w-0 flex-1 truncate">{personLabel(member)}</bdi>
							<Button
								variant="ghost"
								size="xs"
								aria-label={`Remove ${member.displayName} from Team ${team.name}`}
								disabled={pending}
								onClick={() => onRemoveMember(team, member)}
							>
								Remove
							</Button>
						</li>
					))}
				</ul>
			)}
			{!mentorOff && items.length > 0 && (
				<div className="flex flex-wrap items-center gap-2" data-agent-hidden>
					<Select<string> value={chosen} items={items} disabled={pending} onValueChange={setChosen}>
						<SelectTrigger
							size="sm"
							className="w-full sm:w-64"
							aria-label={`Choose a member to add to Team ${team.name}`}
						>
							<SelectValue placeholder="Choose a workspace member" />
						</SelectTrigger>
						<SelectContent aria-label={`Choose a member to add to Team ${team.name}`}>
							{items.map((item) => (
								<SelectItem key={item.value} value={item.value}>
									{item.label}
								</SelectItem>
							))}
						</SelectContent>
					</Select>
					<Button
						variant="outline"
						size="sm"
						pending={pending}
						disabled={chosen === null}
						onClick={() => {
							if (chosen !== null) {
								onAddMember(team, Number(chosen));
								setChosen(null);
							}
						}}
					>
						Add to team
					</Button>
				</div>
			)}
			{joinLink}
			{!mentorOff && (
				<TeamReviewSetup
					teamName={team.name}
					setup={team.reviewSetup}
					practices={practices}
					onOffer={() => onOfferSetup(team)}
					onWithdraw={() => onWithdrawSetup(team)}
					pending={pending}
				/>
			)}
			<Button
				variant="ghost"
				size="sm"
				className="w-fit text-destructive"
				// A removed team project cannot come back.
				data-agent-hidden
				disabled={pending}
				onClick={() => onRemoveTeam(team)}
			>
				Remove team project
			</Button>
		</article>
	);
}
