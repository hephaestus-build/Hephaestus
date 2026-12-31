import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ProfileTextDialog } from "./ProfileTextDialog";

const saved = {
	id: "goal",
	revision: 3,
	words: "Write review comments that say why a change matters.",
	startedBy: "PERSON",
	state: "ACTIVE",
} as const;

const meta = preview.meta({
	component: ProfileTextDialog,
	args: { text: { kind: "goal" }, error: null, onSave: fn(), onClose: fn() },
});

/** A first goal. Save sends the words without the space around them. */
export const NewGoal = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog", { name: "Add a learning goal" }));
		const save = dialog.getByRole("button", { name: "Save" });
		await expect(save).toBeDisabled();
		await userEvent.type(dialog.getByRole("textbox"), "  Explain one test.  ");
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith({ kind: "goal" }, "Explain one test.");
	},
});

export const SavedPreference = meta.story({
	args: {
		text: { kind: "preference", saved: { id: "always", words: "Ask me a question first." } },
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("textbox")).toHaveValue("Ask me a question first.");
		await expect(dialog.getByRole("button", { name: "Save" })).toBeDisabled();
	},
});

export const NewNote = meta.story({ args: { text: { kind: "note" } } });

export const Saving = meta.story({ args: { text: { kind: "goal", saved }, pending: true } });

/** Somebody saved other words first. The dialog shows them, and a second save replaces them. */
export const ChangedElsewhere = meta.story({
	args: { text: { kind: "goal", saved }, error: { status: 409 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent(saved.words);
	},
});

export const DeletedElsewhere = meta.story({
	args: { text: { kind: "goal" }, error: { status: 409 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent("Save again to add them.");
	},
});

export const Failed = meta.story({
	args: { text: { kind: "goal", saved }, error: { status: 500 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent("We could not save this");
	},
});
