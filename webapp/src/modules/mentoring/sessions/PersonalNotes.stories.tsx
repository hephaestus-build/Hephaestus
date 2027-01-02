import { useState } from "react";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { PersonalNote } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { KEPT_NOTE, NOTES, OWN_NOTE } from "./activity-fixtures";
import { type NoteSave, PersonalNotes, type PersonalNotesProps } from "./PersonalNotes";

const onSave = fn<(save: NoteSave) => Promise<boolean>>(async () => true);
const onSaveRefused = fn<(save: NoteSave) => Promise<boolean>>(async () => false);

const meta = preview.meta({
	component: PersonalNotes,
	args: {
		state: { status: "ready", notes: NOTES },
		onSave,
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
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		const text = canvas.getByRole("textbox", { name: "Note" });
		await expect(text).toHaveFocus();
		await expect(text).toHaveValue(OWN_NOTE.text);
		// One form at a time, so that a second one cannot replace what the reader writes in the first.
		await expect(canvas.getByRole("button", { name: "Edit note 1" })).toBeDisabled();
		// Nothing changed yet, so there is nothing to save.
		await expect(canvas.getByRole("button", { name: "Save note" })).toBeDisabled();
		await userEvent.clear(text);
		await userEvent.type(text, "I want to write smaller pull requests.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(onSave).toHaveBeenCalledOnce();
		await expect(onSave).toHaveBeenCalledWith({
			id: OWN_NOTE.id,
			text: "I want to write smaller pull requests.",
			note: OWN_NOTE,
		});
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

export const Adding = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add note" }));
		const text = canvas.getByRole("textbox", { name: "New note" });
		await expect(text).toHaveFocus();
		await userEvent.type(text, "Ask me before you suggest a rewrite.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(onSave).toHaveBeenCalledOnce();
		const [save] = onSave.mock.lastCall ?? [];
		await expect(save?.id).toMatch(/^[\da-f-]{36}$/u);
		await expect(save?.text).toBe("Ask me before you suggest a rewrite.");
		await expect(save?.note).toBeUndefined();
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

/**
 * The server refused the text. The form stays open with the reader's words and says why. The next
 * form starts without that message.
 */
export const CouldNotSave = meta.story({
	args: {
		onSave: onSaveRefused,
		change: { id: "note-2", action: "save", pending: false, error: new Error("offline") },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		const text = canvas.getByRole("textbox", { name: "Note" });
		await expect(canvas.queryByText("We could not save your note")).toBeNull();
		await userEvent.type(text, " Also in reviews.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(canvas.getByText("We could not save your note")).toBeVisible();
		await expect(text).toHaveValue(`${OWN_NOTE.text} Also in reviews.`);
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		await expect(canvas.queryByText("We could not save your note")).toBeNull();
	},
});

/** The server refuses the save because the note is no longer what the reader opened, and the next read is `after`. */
function SaveRefused({ after, ...args }: PersonalNotesProps & { after: PersonalNote[] }) {
	const [refused, setRefused] = useState<unknown>();
	return (
		<PersonalNotes
			{...args}
			state={{ status: "ready", notes: refused === undefined ? NOTES : after }}
			change={
				refused === undefined
					? undefined
					: { id: OWN_NOTE.id, action: "save", pending: false, error: refused }
			}
			onSave={async (save) => {
				setRefused({ status: 409 });
				return args.onSave(save);
			}}
		/>
	);
}

/**
 * Hephaestus wrote the note again while the reader changed it. The form keeps the reader's words,
 * shows what the note says now, and Save sends the words for that newer note.
 */
export const ChangedWhileEditing = meta.story({
	args: { onSave: onSaveRefused },
	render: (args) => (
		<SaveRefused
			{...args}
			after={[
				KEPT_NOTE,
				{ ...OWN_NOTE, revision: OWN_NOTE.revision + 1, text: "Small pull requests." },
			]}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), " Also in reviews.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(await canvas.findByText("This note changed while you edited it")).toBeVisible();
		await expect(canvas.getByText(/It now says: “Small pull requests\.”/u)).toBeVisible();
		await expect(canvas.queryByText("We could not save your note")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		const [save] = onSaveRefused.mock.lastCall ?? [];
		await expect(save?.id).toBe(OWN_NOTE.id);
		await expect(save?.text).toBe(`${OWN_NOTE.text} Also in reviews.`);
		await expect(save?.note?.revision).toBe(OWN_NOTE.revision + 1);
	},
});

/**
 * Hephaestus deleted the note while the reader changed it. The words stay in a form above the
 * list, and Save keeps them as a new note.
 */
export const DeletedWhileEditing = meta.story({
	args: { onSave: onSaveRefused },
	render: (args) => <SaveRefused {...args} after={[KEPT_NOTE]} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit note 2" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Note" }), " Also in reviews.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(
			await canvas.findByText("This note was deleted while you edited it"),
		).toBeVisible();
		await expect(canvas.queryByText("We could not save your note")).toBeNull();
		await expect(canvas.getByRole("textbox", { name: "Note" })).toHaveValue(
			`${OWN_NOTE.text} Also in reviews.`,
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		// A new id, because the old note is gone and its id with it.
		const [save] = onSaveRefused.mock.lastCall ?? [];
		await expect(save?.id).not.toBe(OWN_NOTE.id);
		await expect(save?.text).toBe(`${OWN_NOTE.text} Also in reviews.`);
		await expect(save?.note).toBeUndefined();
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

/** The notes could not be read again. The list stays as it was read last, and says so. */
export const CouldNotRefresh = meta.story({
	args: {
		state: {
			status: "ready",
			notes: NOTES,
			refreshFailure: { error: new Error("offline"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t refresh your notes")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
	},
});

/** The server took the change, but the list is older than it. The page says that nothing is lost. */
export const SavedButNotShownYet = meta.story({
	args: {
		state: {
			status: "ready",
			notes: NOTES,
			refreshFailure: { error: new Error("offline"), pending: false, onRetry: fn() },
			isMissingSavedChange: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Your change is saved, but this list does not show it yet"),
		).toBeVisible();
		await expect(canvas.queryByText("Couldn’t refresh your notes")).toBeNull();
	},
});

/** A later read is refused, so the list leaves. A note that the reader writes stays above the message. */
export const CouldNotLoadWhileWriting = meta.story({
	render: (args) => <NotesLostWhileWriting {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add note" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "New note" }), "Ask first.");
		await userEvent.click(canvas.getByRole("button", { name: "Lose the notes" }));
		await expect(canvas.getByText("You do not have access to your notes")).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "New note" })).toHaveValue("Ask first.");
	},
});

const onRetry = fn();

function NotesLostWhileWriting(args: PersonalNotesProps) {
	const [lost, setLost] = useState(false);
	return (
		<div className="flex flex-col gap-4">
			<PersonalNotes
				{...args}
				state={
					lost ? { status: "error", error: { status: 403 }, pending: false, onRetry } : args.state
				}
			/>
			<button type="button" className="self-start text-sm underline" onClick={() => setLost(true)}>
				Lose the notes
			</button>
		</div>
	);
}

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
