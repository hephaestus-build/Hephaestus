import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { countOf } from "@/lib/text";

import type { ManagedEntry } from "./learning-api";
import { learningKindName } from "./learning-words";

export interface DeleteLearningEntryDialogProps {
	/**
	 * The competency or practice to delete, or `null` for a closed dialog. Only an entry that no
	 * criterion, Check or Finding names can be deleted. The pages offer Archive for the others.
	 */
	entry: ManagedEntry | null;
	/** Starts the delete. The dialog closes at once, and the route says afterwards if the server refused. */
	onConfirm: (entry: ManagedEntry) => void;
	onClose: () => void;
}

/** Asks before a competency or a practice is deleted, and says what goes with it and what stays. */
export function DeleteLearningEntryDialog({
	entry,
	onConfirm,
	onClose,
}: DeleteLearningEntryDialogProps) {
	return (
		<ConfirmDialog
			subject={entry}
			title={(subject) => `Delete “${subject.name}”?`}
			description={(subject) => <WhatIsDeleted entry={subject} />}
			confirmLabel={(subject) => `Delete ${learningKindName(subject.kind).toLowerCase()}`}
			onConfirm={onConfirm}
			onClose={onClose}
		/>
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
			{entry.origin === "OWN"
				? " You cannot undo this."
				: " You cannot undo this, but you can take it from the catalog again."}
		</>
	);
}
