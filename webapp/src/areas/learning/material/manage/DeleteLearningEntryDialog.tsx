import { type ComponentProps, useRef, useState } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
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
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { countOf } from "@/lib/text";

import type { ManagedEntry } from "./learning-api";
import { learningKindName } from "./learning-words";

export interface DeleteLearningEntryDialogProps {
	/**
	 * The competency or practice to delete, or `null` for a closed dialog. The route keeps it until
	 * the server has deleted it, so the dialog stays open while the delete runs and after a failure.
	 * The question is about the entry as it was when the dialog opened: a later read of the same
	 * entry does not change it.
	 */
	entry: ManagedEntry | null;
	/** The delete is on its way. The dialog takes no second press and does not close. */
	pending: boolean;
	/**
	 * Why the last delete of this entry did not happen. `IN_USE`: a criterion, a Check or a Finding
	 * names the entry now (409 `learning-entry-in-use`). `CHANGED`: its version in use or its draft
	 * is no longer the one of the question (409 `changed-since-shown`). Every other failure gives
	 * its error.
	 */
	failure: "IN_USE" | "CHANGED" | { error: unknown } | null;
	/**
	 * The entry is the one of the question. The server takes its `currentVersion` and the revision
	 * of its draft, and refuses if one of them changed.
	 */
	onConfirm: (entry: ManagedEntry) => void;
	/** The milder way, for an entry that members see. Runs at once, and the dialog closes. */
	onArchive: (entry: ManagedEntry) => void;
	onClose: () => void;
	/** Where the focus goes after the delete, when the row that opened the dialog is gone. */
	finalFocus?: ComponentProps<typeof AlertDialogContent>["finalFocus"];
}

/**
 * Asks before a competency or a practice is deleted, and says what goes with it and what stays.
 * A delete does not come back, so the dialog offers Archive beside it. It stays open until the
 * server has answered, and it shows a refusal where the admin asked.
 */
export function DeleteLearningEntryDialog({
	entry,
	pending,
	onClose,
	finalFocus,
	...question
}: DeleteLearningEntryDialogProps) {
	// The entry of the question. A closing dialog still shows it, and a read behind the open dialog
	// does not replace it: the admin said yes to what the dialog opened with.
	const [shown, setShown] = useState(entry);
	const [given, setGiven] = useState(entry);
	if (entry !== given) {
		setGiven(entry);
		if (entry !== null && entry.key !== given?.key) {
			setShown(entry);
		}
	}
	return (
		<AlertDialog
			open={entry !== null}
			onOpenChange={(open, details) => {
				if (pending) {
					details.cancel();
				} else if (!open) {
					onClose();
				}
			}}
		>
			<AlertDialogContent finalFocus={finalFocus}>
				{shown !== null && (
					<DeleteQuestion entry={shown} pending={pending} onClose={onClose} {...question} />
				)}
			</AlertDialogContent>
		</AlertDialog>
	);
}

function DeleteQuestion({
	entry,
	pending,
	failure,
	onConfirm,
	onArchive,
	onClose,
}: Omit<DeleteLearningEntryDialogProps, "entry" | "finalFocus"> & { entry: ManagedEntry }) {
	const footer = useRef<HTMLDivElement>(null);
	// Delete goes when the server refuses for good. The first button is the safe one.
	const keepFocusAfterRefusal = useFocusOnLeave(
		() => footer.current?.querySelector("button") ?? null,
	);
	const kind = learningKindName(entry.kind).toLowerCase();
	const inUse = failure === "IN_USE";
	const refused = inUse || failure === "CHANGED";
	const archives = entry.state === "ACTIVE";
	return (
		<>
			<AlertDialogHeader>
				<AlertDialogTitle>Delete “{entry.name}”?</AlertDialogTitle>
				<AlertDialogDescription>
					<WhatIsDeleted entry={entry} />
				</AlertDialogDescription>
			</AlertDialogHeader>
			<AlertRegion priority="assertive">
				{inUse && (
					<Alert variant="warning">
						<AlertTitle>This {kind} cannot be deleted</AlertTitle>
						<AlertDescription>
							A question, a Check or a Finding names it now.
							{entry.state === "ARCHIVED" && " It stays archived, so members do not see it."}
							{entry.state === "DRAFT" && " Members do not see it while it is a draft."}
						</AlertDescription>
					</Alert>
				)}
				{failure === "CHANGED" && (
					<Alert variant="warning">
						<AlertTitle>This {kind} changed after you asked</AlertTitle>
						<AlertDescription>
							Another admin published a text or saved a draft. Nothing is deleted. Close this and
							look at the {kind} before you delete it.
						</AlertDescription>
					</Alert>
				)}
				{typeof failure === "object" && failure !== null && (
					<QueryErrorAlert title={`We could not delete this ${kind}`} error={failure.error} />
				)}
			</AlertRegion>
			<AlertDialogFooter ref={footer}>
				<AlertDialogCancel disabled={pending}>{refused ? "Close" : "Cancel"}</AlertDialogCancel>
				{archives && (
					<Button
						variant={inUse ? "default" : "outline"}
						disabled={pending}
						onClick={() => {
							onArchive(entry);
							onClose();
						}}
					>
						Archive
					</Button>
				)}
				{!refused && (
					<AlertDialogAction
						ref={keepFocusAfterRefusal}
						variant="destructive"
						className="min-w-36"
						pending={pending}
						onClick={() => onConfirm(entry)}
					>
						{pending ? "Deleting…" : `Delete ${kind}`}
					</AlertDialogAction>
				)}
			</AlertDialogFooter>
		</>
	);
}

function WhatIsDeleted({ entry }: { entry: ManagedEntry }) {
	return (
		<>
			{entry.state === "DRAFT"
				? "Its draft is deleted."
				: "Its text is deleted, with its draft and every version."}
			{entry.state === "ACTIVE" && " Members no longer see it on Learning."}
			{entry.material.length > 0 &&
				` Its ${countOf(entry.material.length, "practice stays", "practices stay")}. A practice with no other competency then stands under Other.`}
			{entry.kind === "COMPETENCY" &&
				entry.state !== "DRAFT" &&
				" Members keep their goals for this competency, with the name that they chose."}
			{entry.origin === "OWN"
				? " You cannot undo this."
				: " You cannot undo this, but you can take it from the catalog again."}
			{entry.state === "ACTIVE" && " To hide it from members and keep its text, archive it."}
		</>
	);
}
