import { Trash2Icon } from "lucide-react";
import { useRef } from "react";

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
import { Button } from "@/components/ui/button";

export interface DeleteConversationActionProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	pending: boolean;
	/** The server's words for a delete that failed. The conversation stays as it was. */
	failure?: string;
	onConfirm: () => void;
}

/**
 * The person's own way to erase their whole conversation. It asks first: nothing undoes an erasure,
 * so the confirm step is the only safeguard. The dialog stays open until the delete succeeds, so a
 * failure shows where the person chose to delete.
 */
export function DeleteConversationAction({
	open,
	onOpenChange,
	pending,
	failure,
	onConfirm,
}: DeleteConversationActionProps) {
	const titleRef = useRef<HTMLHeadingElement>(null);
	let confirm = "Delete conversation";
	if (pending) {
		confirm = "Deleting…";
	} else if (failure !== undefined) {
		confirm = "Try again";
	}
	return (
		<>
			<Button variant="ghost" size="sm" onClick={() => onOpenChange(true)}>
				<Trash2Icon aria-hidden />
				Delete this conversation
			</Button>
			<AlertDialog open={open} onOpenChange={onOpenChange}>
				<AlertDialogContent initialFocus={() => titleRef.current}>
					<AlertDialogHeader>
						<AlertDialogTitle ref={titleRef} tabIndex={-1}>
							Delete this conversation?
						</AlertDialogTitle>
						<AlertDialogDescription>
							This deletes every question and answer in it, and you cannot undo it. An answer
							Hephaestus is still writing stops.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{failure !== undefined && (
						<Alert variant="destructive">
							<AlertDescription>{failure}</AlertDescription>
						</Alert>
					)}
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						{/* Pending, not disabled, while the delete runs: it keeps the reader's focus. */}
						<AlertDialogAction variant="destructive" pending={pending} onClick={onConfirm}>
							{confirm}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}
