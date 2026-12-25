import type { AdminAccountView } from "@/api/types.gen";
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
import { firstNonBlank } from "@/lib/text";

export interface ForceSignOutDialogProps {
	/** The account whose sessions end. */
	user: AdminAccountView | null;
	open: boolean;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/** Revokes every active session of the account. */
	onConfirm: () => void;
}

/** Asks an instance admin to confirm signing an account out of every session. */
export function ForceSignOutDialog({
	user,
	open,
	pending,
	onOpenChange,
	onConfirm,
}: ForceSignOutDialogProps) {
	return (
		<AlertDialog open={open} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>
						Force sign out {firstNonBlank(user?.displayName) ?? "this user"}?
					</AlertDialogTitle>
					<AlertDialogDescription>
						This revokes all of the account’s active sessions immediately, so they will have to sign
						in again. You cannot undo this.
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					{/* Pending, not disabled, while the sign-out runs: it keeps the reader's focus. */}
					<AlertDialogAction variant="destructive" pending={pending} onClick={onConfirm}>
						{pending ? "Signing out…" : "Force sign out"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
