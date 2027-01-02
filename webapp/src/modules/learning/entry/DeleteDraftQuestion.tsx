import type { ManagedLearningEntry } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";

import { typeNoun } from "./entry-words";

/** The question before a draft that nobody published is deleted. */
export function DeleteDraftQuestion({
	entry,
	onConfirm,
	onClose,
}: {
	entry: ManagedLearningEntry | null;
	onConfirm: (entry: ManagedLearningEntry) => void;
	onClose: () => void;
}) {
	return (
		<ConfirmDialog
			subject={entry}
			title={({ name }) => `Delete “${name}”?`}
			description={({ type }) =>
				`Members never saw this ${typeNoun(type)}. Its text is deleted, and you cannot undo this.`
			}
			confirmLabel={({ type }) => `Delete ${typeNoun(type)}`}
			onConfirm={onConfirm}
			onClose={onClose}
		/>
	);
}
