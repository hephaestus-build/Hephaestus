import type { Practice } from "@/api/types.gen";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";

import { currentDefinition } from "./practice-definition-fields";

export interface WorkspaceDeletePracticeDialogProps {
	/** The practice to delete. Non-null opens the dialog. */
	practice: Practice | null;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	onConfirm: (practice: Practice) => void;
}

/** Asks a workspace admin to confirm deleting a practice, which works only before its first review or trial. */
export function WorkspaceDeletePracticeDialog({
	practice,
	pending,
	onOpenChange,
	onConfirm,
}: WorkspaceDeletePracticeDialogProps) {
	return (
		<AlertDialog open={practice !== null} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>
						Delete practice “{practice === null ? "" : currentDefinition(practice).name}”?
					</AlertDialogTitle>
					<AlertDialogDescription>
						This deletes the practice. You cannot undo this. If it was ever reviewed or tried,
						Hephaestus refuses. To stop it instead, set Reviewed by to Nobody.
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					{/* Pending, not disabled, while the delete runs: it keeps the reader's focus. */}
					<AlertDialogAction
						variant="destructive"
						className="min-w-28"
						pending={pending}
						onClick={() => {
							if (practice !== null) {
								onConfirm(practice);
							}
						}}
					>
						{pending ? "Deleting…" : "Delete practice"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
