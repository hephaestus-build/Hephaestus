import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { TextDialog, type WrittenText } from "./TextDialog";

const text: WrittenText = {
	title: "Add a goal",
	description: "Hephaestus reads this when it talks with you.",
	label: "What do you want to reach?",
	placeholder: "For example: write review comments that say why.",
	saved: "",
};
const saved = { ...text, title: "Edit your goal", saved: "Say why a change matters." };

const meta = preview.meta({
	component: TextDialog,
	args: { text, error: null, onSave: fn(), onClose: fn() },
});

/** Save sends the words without the space around them. */
export const NewText = meta.story({
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog", { name: text.title }));
		const save = dialog.getByRole("button", { name: "Save" });
		await expect(save).toBeDisabled();
		await userEvent.type(dialog.getByRole("textbox"), "  Explain one test.  ");
		await userEvent.click(save);
		await expect(args.onSave).toHaveBeenCalledWith("Explain one test.");
	},
});

export const SavedText = meta.story({
	args: { text: saved },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("textbox")).toHaveValue(saved.saved);
		await expect(dialog.getByRole("button", { name: "Save" })).toBeDisabled();
	},
});

export const Saving = meta.story({ args: { text: saved, pending: true } });

/** Somebody saved other words first. The dialog shows them, and a second save replaces them. */
export const ChangedElsewhere = meta.story({
	args: { text: saved, error: { status: 409 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent(saved.saved);
	},
});

export const DeletedElsewhere = meta.story({
	args: { error: { status: 409 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent("Save again to add them.");
	},
});

export const Failed = meta.story({
	args: { text: saved, error: { status: 500 } },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent("We could not save this");
	},
});
