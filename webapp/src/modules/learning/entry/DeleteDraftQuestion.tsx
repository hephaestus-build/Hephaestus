import type { ManagedLearningEntry } from "@/api/types.gen";
import { ConfirmDialog, type ConfirmDialogProps } from "@/components/patterns/forms/ConfirmDialog";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { typeNoun } from "./entry-words";

/** The question before a draft that nobody published is deleted. */
export function DeleteDraftQuestion({
	entry,
	onConfirm,
	onClose,
	finalFocus,
}: {
	entry: ManagedLearningEntry | null;
	onConfirm: (entry: ManagedLearningEntry) => void;
	onClose: () => void;
	finalFocus?: ConfirmDialogProps<ManagedLearningEntry>["finalFocus"];
}) {
	// On the page of the draft, a delete leads to the list, often before this question has closed.
	const keepFocusOnPage = useFocusOnLeave("main-content");
	return (
		<ConfirmDialog
			ref={keepFocusOnPage}
			finalFocus={finalFocus}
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
