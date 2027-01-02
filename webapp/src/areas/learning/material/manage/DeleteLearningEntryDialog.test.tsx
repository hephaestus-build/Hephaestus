import { fireEvent, render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";

import { DeleteLearningEntryDialog } from "./DeleteLearningEntryDialog";
import { entryByKey } from "./learning-fixtures";

/** A practice with version 3 in use and no draft. */
const asked = entryByKey("ask-early");

function dialog(entry: typeof asked | null, onConfirm: (entry: typeof asked) => void) {
	return (
		<DeleteLearningEntryDialog
			entry={entry}
			pending={false}
			failure={null}
			onConfirm={onConfirm}
			onArchive={vi.fn()}
			onClose={vi.fn()}
		/>
	);
}

const confirm = () => fireEvent.click(screen.getByRole("button", { name: "Delete practice" }));

it("deletes the entry of the question, also after a read brought a newer one behind the dialog", () => {
	const onConfirm = vi.fn();
	const { rerender } = render(dialog(asked, onConfirm));

	rerender(dialog({ ...asked, currentVersion: 4 }, onConfirm));
	confirm();

	expect(onConfirm).toHaveBeenCalledExactlyOnceWith(asked);
});

it("asks about the entry as it is when the dialog opens again", () => {
	const onConfirm = vi.fn();
	const published = { ...asked, currentVersion: 4 };
	const { rerender } = render(dialog(asked, onConfirm));

	rerender(dialog(null, onConfirm));
	rerender(dialog(published, onConfirm));
	confirm();

	expect(onConfirm).toHaveBeenCalledExactlyOnceWith(published);
});
