import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";

import type { TeamProjectRow } from "./team-projects";

export interface WithdrawReviewSetupDialogProps {
	/** The team waiting for the admin's confirmation; `null` keeps the dialog closed. */
	team: TeamProjectRow | null;
	onConfirm: (team: TeamProjectRow) => void;
	/** Clears `team`. Called on dismissal and right after `onConfirm`. */
	onClose: () => void;
}

/** Asks before a team's review setup is withdrawn. An admin can offer a setup again. */
export function WithdrawReviewSetupDialog({
	team,
	onConfirm,
	onClose,
}: WithdrawReviewSetupDialogProps) {
	return (
		<ConfirmDialog
			subject={team}
			title={({ name }) => `Withdraw the review setup of Team ${name}?`}
			description="The team has no review setup until you offer one again. A review that already started keeps its setup."
			confirmLabel="Withdraw review setup"
			confirmVariant="default"
			onConfirm={onConfirm}
			onClose={onClose}
			agentHidden
		/>
	);
}
