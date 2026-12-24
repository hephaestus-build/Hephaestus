import type { ComponentProps } from "react";

import type { PracticeGroup } from "@/api/types.gen";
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

export interface WorkspaceDeletePracticeGroupDialogProps {
	/** The group to delete. Non-null opens the dialog. */
	group: PracticeGroup | null;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	onConfirm: (group: PracticeGroup) => void;
	/** Where focus goes once the dialog closes. A deleted group takes the control that opened it. */
	finalFocus: ComponentProps<typeof AlertDialogContent>["finalFocus"];
}

/** Asks a workspace admin to confirm deleting a practice group. Its practices stay, unassigned. */
export function WorkspaceDeletePracticeGroupDialog({
	group,
	pending,
	onOpenChange,
	onConfirm,
	finalFocus,
}: WorkspaceDeletePracticeGroupDialogProps) {
	return (
		<AlertDialog open={group !== null} onOpenChange={onOpenChange}>
			<AlertDialogContent finalFocus={finalFocus}>
				<AlertDialogHeader>
					<AlertDialogTitle>Delete group “{group?.name}”?</AlertDialogTitle>
					<AlertDialogDescription>
						Its practices stay in the workspace, unassigned, with their observations.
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
							if (group !== null) {
								onConfirm(group);
							}
						}}
					>
						{pending ? "Deleting…" : "Delete group"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
