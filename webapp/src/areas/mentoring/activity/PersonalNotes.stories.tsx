import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { KEPT_NOTE, NOTES, OWN_NOTE } from "./fixtures";
import { PersonalNotes } from "./PersonalNotes";

const meta = preview.meta({
	component: PersonalNotes,
	args: {
		state: { status: "ready", notes: NOTES },
		onSave: fn(async () => true),
		onDelete: fn(),
	},
});

/** The page says what a note is and who reads it. Each note says who wrote it and carries its own actions. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no admin can open them in the app/u)).toBeVisible();
		const [first, second] = within(canvas.getByRole("list", { name: "Notes" })).getAllByRole(
			"listitem",
		);
		await expect(first).toHaveTextContent("Written by Hephaestus");
		await expect(second).toHaveTextContent("Written by you");
		await expect(canvas.getByRole("button", { name: "Edit note 1" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Delete note 2" })).toBeVisible();
	},
});

/** Edit opens the text in place of the note, with the cursor in it. Save sends the new text and closes. */
export const Editing = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		const text = canvas.getByRole("textbox", { name: "Note" });
		await expect(text).toHaveFocus();
		await expect(text).toHaveValue(OWN_NOTE.text);
		// Nothing changed yet, so there is nothing to save.
		await expect(canvas.getByRole("button", { name: "Save note" })).toBeDisabled();
		await userEvent.clear(text);
		await userEvent.type(text, "I want to write smaller pull requests.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(args.onSave).toHaveBeenCalledWith(
			"I want to write smaller pull requests.",
			OWN_NOTE,
		);
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

export const Adding = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add note" }));
		const text = canvas.getByRole("textbox", { name: "New note" });
		await expect(text).toHaveFocus();
		await userEvent.type(text, "Ask me before you suggest a rewrite.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(args.onSave).toHaveBeenCalledWith(
			"Ask me before you suggest a rewrite.",
			undefined,
		);
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

/** Cancel closes the form and leaves the note as it was. */
export const EditCancelled = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 1" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), " More.");
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onSave).not.toHaveBeenCalled();
		await expect(canvas.getByText(KEPT_NOTE.text)).toBeVisible();
	},
});

/** The server refused the text. The form stays open with the reader's words and says why. */
export const CouldNotSave = meta.story({
	args: {
		onSave: fn(async () => false),
		change: { id: "note-2", action: "save", pending: false, error: new Error("offline") },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		const text = canvas.getByRole("textbox", { name: "Note" });
		await userEvent.type(text, " Also in reviews.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(canvas.getByText("We could not save your note")).toBeVisible();
		await expect(text).toHaveValue(`${OWN_NOTE.text} Also in reviews.`);
	},
});

/** Delete asks first, because the note cannot come back. */
export const Deleting = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete note 1" }));
		const dialog = within(await screen.findByRole("alertdialog", { name: "Delete this note?" }));
		await expect(args.onDelete).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Delete note" }));
		await expect(args.onDelete).toHaveBeenCalledOnce();
		await expect(args.onDelete).toHaveBeenCalledWith(KEPT_NOTE);
	},
});

export const CouldNotDelete = meta.story({
	args: {
		change: { id: "note-1", action: "delete", pending: false, error: new Error("offline") },
	},
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("listitem");
		await expect(first).toHaveTextContent("We could not delete your note");
		await expect(second).not.toHaveTextContent("We could not delete your note");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", notes: [] } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("No notes yet")).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: "Add note" })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Add note" }));
		await expect(canvas.getByRole("textbox", { name: "New note" })).toHaveFocus();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading notes…");
	},
});

export const CouldNotLoad = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your notes")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const LongNoteOnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			notes: [
				{
					id: "note-long",
					revision: 1,
					own: false,
					text: "Works mostly on the payments service (payments-service/src/main/java/org/example/payments/reconciliation/ReconciliationBatchSchedulerConfiguration.java) and asked twice how to write a test for a scheduled job without waiting for the clock.\n\nPrefers one example over a list of rules.",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Prefers one example/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});
