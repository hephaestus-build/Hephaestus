import { ConfirmDialog, type ConfirmDialogProps } from "@/components/patterns/forms/ConfirmDialog";

import type { WorkspaceMemberRow } from "./workspace-members";

export interface WorkspaceRemoveMemberDialogProps {
	/** The member waiting for the reader's confirmation; `null` keeps the dialog closed. */
	member: WorkspaceMemberRow | null;
	hasRoster?: boolean;
	onConfirm: (member: WorkspaceMemberRow) => void;
	/** Clears `member`. Called on dismissal and right after `onConfirm`. */
	onClose: () => void;
	/** The member's Actions menu, which the removal came from. */
	finalFocus?: ConfirmDialogProps<WorkspaceMemberRow>["finalFocus"];
}

/**
 * Asks before a member leaves the workspace. Removal keeps the membership as a left one, so the
 * row stays and offers Add back. This dialog closes on confirm, and the row reports the outcome
 * (ADR 0027).
 */
export function WorkspaceRemoveMemberDialog({
	member,
	hasRoster,
	onConfirm,
	onClose,
	finalFocus,
}: WorkspaceRemoveMemberDialogProps) {
	return (
		<ConfirmDialog
			subject={member}
			title={({ name }) => `Remove ${name} from this workspace?`}
			description={({ name }) =>
				[
					`${name} loses access to this workspace, and Hephaestus stops sending them practice feedback here.`,
					"Their history stays recorded, and you can add them back on this page.",
					"Any current invitation link stops working for everyone.",
					hasRoster === false
						? null
						: "If a connected roster includes this person, the next sync can add them again.",
				]
					.filter((sentence) => sentence !== null)
					.join(" ")
			}
			confirmLabel="Remove from workspace"
			onConfirm={onConfirm}
			onClose={onClose}
			finalFocus={finalFocus}
		/>
	);
}
