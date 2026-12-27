import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";

import type { TeamProjectPerson, TeamProjectRow } from "./team-projects";

export interface TeamMemberRemoval {
	team: TeamProjectRow;
	member: TeamProjectPerson;
}

export interface RemoveTeamMemberDialogProps {
	/** The removal waiting for the admin's confirmation; `null` keeps the dialog closed. */
	removal: TeamMemberRemoval | null;
	onConfirm: (removal: TeamMemberRemoval) => void;
	/** Clears `removal`. Called on dismissal and right after `onConfirm`. */
	onClose: () => void;
}

/**
 * Asks before a member leaves a team project, because the removal changes who can read the team's work at once, and
 * it deletes the member's notes on the versions that they sent. The versions stay with the team.
 */
export function RemoveTeamMemberDialog({
	removal,
	onConfirm,
	onClose,
}: RemoveTeamMemberDialogProps) {
	return (
		<ConfirmDialog
			subject={removal}
			title={({ team, member }) => `Remove ${member.displayName} from Team ${team.name}?`}
			description={({ member }) =>
				`${member.displayName} loses access to this team’s reviews, review discussions and decisions at once. The versions they sent stay with the team, and their notes on those versions are deleted. Their own messages stay under their name. If you add them again, they can read the whole discussion again.`
			}
			confirmLabel="Remove from team"
			onConfirm={onConfirm}
			onClose={onClose}
			agentHidden
		/>
	);
}
