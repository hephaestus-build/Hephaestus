import { CircleAlert } from "lucide-react";

import type { Practice } from "@/api/types.gen";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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

import { currentDefinition } from "@/lib/practice-definition";

export interface WorkspaceStopPracticeDialogProps {
	/** The practice to stop. Non-null opens the dialog. */
	practice: Practice | null;
	pending: boolean;
	/** Why the last attempt failed, in the server's words. */
	error?: string;
	/** Asks to close the dialog. A close while pending is ignored. */
	onOpenChange: (open: boolean) => void;
	onConfirm: (practice: Practice) => void;
}

/**
 * Asks a workspace admin to confirm stopping a practice, because feedback that waits is then never
 * sent, also not after a resume. Resuming needs no confirmation: it loses nothing.
 */
export function WorkspaceStopPracticeDialog({
	practice,
	pending,
	error,
	onOpenChange,
	onConfirm,
}: WorkspaceStopPracticeDialogProps) {
	return (
		<AlertDialog
			open={practice !== null}
			onOpenChange={(open, details) => {
				// A dismissal while the request runs would hide whether it worked.
				if (pending) {
					details.cancel();
					return;
				}
				onOpenChange(open);
			}}
		>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>
						Stop practice “{practice === null ? "" : currentDefinition(practice).name}”?
					</AlertDialogTitle>
					<AlertDialogDescription>
						New reviews skip this practice. Pending feedback won’t be sent, even after you resume.
						The version, results, feedback mode and group stay unchanged. You can resume at any
						time.
					</AlertDialogDescription>
				</AlertDialogHeader>
				{error !== undefined && (
					<Alert variant="destructive">
						<CircleAlert />
						<AlertTitle>Couldn’t stop the practice</AlertTitle>
						<AlertDescription>{error}</AlertDescription>
					</Alert>
				)}
				<AlertDialogFooter>
					<AlertDialogCancel disabled={pending}>Cancel</AlertDialogCancel>
					<AlertDialogAction
						className="min-w-28"
						pending={pending}
						onClick={() => {
							if (practice !== null) {
								onConfirm(practice);
							}
						}}
					>
						{pending ? "Stopping…" : "Stop practice"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
