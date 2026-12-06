import { useState } from "react";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import {
	DeleteConversationAction,
	type DeleteConversationActionProps,
} from "./DeleteConversationAction";

/** Holds the open state, as the page that shows the conversation does. */
function WithOpenState(props: DeleteConversationActionProps) {
	const [open, setOpen] = useState(props.open);
	return (
		<DeleteConversationAction
			{...props}
			open={open}
			onOpenChange={(next) => {
				setOpen(next);
				props.onOpenChange(next);
			}}
		/>
	);
}

/**
 * **Delete this conversation**: the person erases every question and answer of their conversation,
 * after one confirm step. The page that shows the conversation owns the dialog's open state.
 */
const meta = preview.meta({
	component: DeleteConversationAction,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { open: false, onOpenChange: fn(), pending: false, onConfirm: fn() },
	render: (args) => <WithOpenState {...args} />,
});

/** The confirm step says what goes, that nothing undoes it, and that a running answer stops. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete this conversation" }));
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		const step = within(dialog);
		await expect(step.getByRole("heading", { name: "Delete this conversation?" })).toBeVisible();
		await expect(dialog).toHaveAccessibleDescription(
			"This deletes every question and answer in it, and you cannot undo it. An answer Hephaestus is still writing stops.",
		);
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(step.getByRole("button", { name: "Delete conversation" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

export const Cancelled = meta.story({
	args: { open: true },
	play: async ({ args, userEvent }) => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** While the delete runs, the confirm button keeps focus and says so. */
export const Deleting = meta.story({
	args: { open: true, pending: true },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog");
		await expect(within(dialog).getByRole("button", { name: "Deleting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A failed delete keeps the dialog open with the server's words, and the confirm button tries again. */
export const Failed = meta.story({
	args: { open: true, failure: "Hephaestus could not delete your conversation right now." },
	play: async ({ args, userEvent }) => {
		const dialog = await screen.findByRole("alertdialog");
		await expectSettledVisible(dialog);
		const step = within(dialog);
		await expect(step.getByRole("alert")).toHaveTextContent(
			"Hephaestus could not delete your conversation right now.",
		);
		await userEvent.click(step.getByRole("button", { name: "Try again" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
	},
});

export const Dark = meta.story({ args: { open: true }, globals: { theme: "dark" } });
