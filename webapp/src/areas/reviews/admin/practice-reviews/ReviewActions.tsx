import { useLevelActionFocus } from "@/components/patterns/details/drawer/use-level-action-focus";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { AlertDialog, AlertDialogTrigger } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";

export interface ReviewActionsProps {
	pending: boolean;
	onCancel: () => void;
}

/** Cancel for a review that still runs: it asks first, because a cancelled review cannot resume. */
export function ReviewActions({ pending, onCancel }: ReviewActionsProps) {
	const { actionRef, finalFocus } = useLevelActionFocus();
	return (
		<AlertDialog>
			<AlertDialogTrigger
				render={
					// Pending, not disabled, keeps the reader's focus while the cancel runs.
					<Button ref={actionRef} variant="outline" pending={pending}>
						{pending ? "Canceling…" : "Cancel review"}
					</Button>
				}
			/>
			<ConfirmDialogContent
				title="Cancel this review?"
				description="The running review stops and cannot be resumed."
				confirmLabel="Cancel review"
				finalFocus={finalFocus}
				confirmVariant="destructive"
				cancelLabel="Keep review running"
				onConfirm={onCancel}
			/>
		</AlertDialog>
	);
}
