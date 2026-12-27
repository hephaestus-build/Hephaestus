import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";

import type { TeamProjectRow } from "./team-projects";

export interface RevokeTeamProjectJoinLinkDialogProps {
	/** The team whose link waits for the admin's confirmation; `null` keeps the dialog closed. */
	team: TeamProjectRow | null;
	onConfirm: (team: TeamProjectRow) => void;
	/** Clears `team`. Called on dismissal and right after `onConfirm`. */
	onClose: () => void;
}

/**
 * Asks before a team's join link stops working, because everyone who still has it loses the way in at once. A new link
 * has a new address, so the old one never works again.
 */
export function RevokeTeamProjectJoinLinkDialog({
	team,
	onConfirm,
	onClose,
}: RevokeTeamProjectJoinLinkDialogProps) {
	return (
		<ConfirmDialog
			subject={team}
			title={({ name }) => `Revoke the join link for Team ${name}?`}
			description="The link stops working immediately. People who already joined stay members. You can create a new link while the team mentor is on."
			confirmLabel="Revoke link"
			onConfirm={onConfirm}
			onClose={onClose}
			agentHidden
		/>
	);
}
