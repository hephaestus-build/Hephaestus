import { useState } from "react";
import { ItemReference } from "@/integrations/items/ItemReference";

import type { OutlineCollection } from "@/api/types.gen";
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

import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

export interface RemoveCollectionAlertDialogProps {
	/** The collection being erased, as the current list reads it. It stays named while the dialog closes. */
	collection: OutlineCollection;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** Confirm removal. Resolves on success (dialog closes), rejects to keep it open. */
	onConfirm: (input: { collectionId: string }) => Promise<void> | void;
	/**
	 * The id of the heading that takes focus once a removal takes the row and this dialog: the row's
	 * Remove button is gone, so focus has nothing to return to.
	 */
	removedFocusId: string;
}

/**
 * Destructive confirmation for removing a mirrored collection. The copy states the real
 * consequence — every mirrored document is erased from Hephaestus, with the feedback on it and the
 * answers that used it — while making clear the source documents in Outline are untouched (unlike Slack messages, the corpus is re-syncable,
 * so no type-to-confirm gate).
 */
export function RemoveCollectionAlertDialog({
	collection,
	open,
	onOpenChange,
	onConfirm,
	removedFocusId,
}: RemoveCollectionAlertDialogProps) {
	const [submitting, setSubmitting] = useState(false);
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);

	const label = (
		<ItemReference to={collection.reference} level="named" textOnly interactive={false} />
	);
	const { documentCount } = collection;

	function handleOpenChange(next: boolean) {
		if (!next) {
			setSubmitting(false);
		}
		onOpenChange(next);
	}

	async function confirm() {
		setSubmitting(true);
		try {
			await onConfirm({ collectionId: collection.collectionId });
			handleOpenChange(false);
		} catch {
			// Rejection = keep the dialog open. The mutation's onError already surfaced the
			// toast, so swallow here rather than let it escape as an unhandled rejection.
		}
		setSubmitting(false);
	}

	return (
		<AlertDialog
			open={open}
			onOpenChange={(next, details) => {
				// A pending removal owns the dialog until its answer, so dismissing cannot clear it.
				if (!next && submitting) {
					details.cancel();
					return;
				}
				handleOpenChange(next);
			}}
		>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>Remove “{label}” and erase its mirror?</AlertDialogTitle>
					<AlertDialogDescription>
						{collection.state === "DELETED" ? (
							<>
								This removes the collection from the list and{" "}
								<strong>permanently erases what Hephaestus still has of it</strong>, with the
								feedback on its documents and each answer that used them. The collection was deleted
								in Outline, so you cannot mirror it again.
							</>
						) : (
							<>
								This stops mirroring the collection and{" "}
								<strong>
									permanently erases{" "}
									{documentCount === 1
										? "its 1 mirrored document"
										: `all ${documentCount} mirrored documents`}{" "}
									from Hephaestus
								</strong>
								. This also erases the feedback on them and each answer that used them. The
								documents in Outline itself are not affected. You can mirror the collection again
								later, but the erased feedback and answers do not come back.
							</>
						)}
					</AlertDialogDescription>
				</AlertDialogHeader>
				<AlertDialogFooter>
					<AlertDialogCancel disabled={submitting}>Cancel</AlertDialogCancel>
					<AlertDialogAction
						ref={keepFocusOnPage}
						variant="destructive"
						pending={submitting}
						onClick={() => {
							void confirm();
						}}
					>
						{submitting ? "Removing…" : "Remove and erase"}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}
