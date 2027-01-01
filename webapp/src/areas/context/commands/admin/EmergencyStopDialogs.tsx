import { CirclePlay, OctagonX } from "lucide-react";

import { Alert, AlertDescription } from "@/components/ui/alert";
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

interface EmergencyStopDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	pending: boolean;
	onConfirm: () => void;
}

export function StopDialog({ open, onOpenChange, pending, onConfirm }: EmergencyStopDialogProps) {
	return (
		<AlertDialog open={open} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>Stop Hephaestus?</AlertDialogTitle>
					<AlertDialogDescription>
						Running reviews in all workspaces end and keep the results they have. They do not start
						again on their own. New reviews wait, conversations pause, and nothing is sent. This
						also turns on silent mode. Sync and sign-in continue.
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					<AlertDialogAction
						pending={pending}
						variant="destructive"
						data-agent-confirm="Stops reviews, conversations and sending in every workspace."
						onClick={onConfirm}
					>
						<OctagonX aria-hidden />
						Stop Hephaestus
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}

export function ResumeDialog({
	open,
	onOpenChange,
	pending,
	unverified,
	onConfirm,
}: EmergencyStopDialogProps & {
	/** The latest read failed, so nobody knows the current state. */
	unverified: boolean;
}) {
	return (
		<AlertDialog open={open} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>Resume Hephaestus?</AlertDialogTitle>
					<AlertDialogDescription>
						Waiting reviews can start and use AI budgets, and conversations continue. Reviews that
						the stop ended do not start again. Silent mode stays on, so nothing is sent until an
						admin turns it off. Check that you fixed the original problem before you continue.
					</AlertDialogDescription>
				</AlertDialogHeader>
				{unverified ? (
					<Alert variant="destructive">
						<AlertDescription>
							We could not verify the current settings. Reload the page, and try again.
						</AlertDescription>
					</Alert>
				) : null}
				<AlertDialogFooter>
					<AlertDialogCancel>Keep Hephaestus stopped</AlertDialogCancel>
					<AlertDialogAction
						pending={pending}
						disabled={pending || unverified}
						data-agent-confirm="Lets reviews and conversations run again in every workspace."
						onClick={onConfirm}
					>
						<CirclePlay aria-hidden />
						Resume Hephaestus
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
