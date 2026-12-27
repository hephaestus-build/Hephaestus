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

import { accountName } from "./account-labels";

export interface AccountStatusDialogProps {
	/** The account to block or unblock. It stays set while the dialog closes, so the words do not change. */
	user: AdminAccountView | null;
	open: boolean;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/** Blocks an active account or unblocks a blocked one. */
	onConfirm: (user: AdminAccountView) => void;
}

function actionLabel(blocked: boolean, pending: boolean): string {
	if (blocked) {
		return pending ? "Unblocking…" : "Unblock account";
	}
	return pending ? "Blocking…" : "Block account";
}

/** Asks an instance admin to confirm blocking or unblocking an account. */
export function AccountStatusDialog({
	user,
	open,
	pending,
	onOpenChange,
	onConfirm,
}: AccountStatusDialogProps) {
	const blocked = user?.status === "BLOCKED";
	const name = accountName(user);
	return (
		<AlertDialog open={open} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>{blocked ? `Unblock ${name}?` : `Block ${name}?`}</AlertDialogTitle>
					<AlertDialogDescription>
						{blocked
							? "They can sign in again. Hephaestus sends a notice to their verified email address, if they have one."
							: "This signs them out everywhere. They cannot sign in until an instance admin unblocks the account. Their workspaces and data stay intact."}
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					<AlertDialogAction
						variant={blocked ? "default" : "destructive"}
						// Pending, not disabled, while the change runs: it keeps the reader's focus.
						disabled={user === null}
						pending={pending}
						onClick={() => {
							if (user !== null) {
								onConfirm(user);
							}
						}}
					>
						{actionLabel(blocked, pending)}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
