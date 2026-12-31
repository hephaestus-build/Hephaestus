import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { ConversationMenu } from "./ConversationMenu";

const meta = preview.meta({
	component: ConversationMenu,
	parameters: { layout: "padded" },
	args: { status: "idle", onDelete: fn() },
});

/** Delete asks first, and says what goes: the messages, the answers that used them, and what stays in Slack. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Conversation options" }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Delete this conversation" }),
		);
		const dialog = await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
		await expect(dialog).toHaveTextContent(
			"Your Slack messages stay in Slack. Hephaestus removes its Slack replies only if they’re less than 24 hours old. You cannot undo this.",
		);
		await expect(args.onDelete).not.toHaveBeenCalled();
		await userEvent.click(screen.getByRole("button", { name: "Delete conversation" }));
		await expect(args.onDelete).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

/** The question before the delete: what goes, what stays in Slack, and that it is final. */
export const Confirming = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Conversation options" }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Delete this conversation" }),
		);
		await waitFor(async () =>
			expect(screen.getByRole("alertdialog", { name: "Delete this conversation?" })).toBeVisible(),
		);
	},
});

/** Cancel keeps the conversation: nothing is sent. */
export const Cancelled = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Conversation options" }));
		await userEvent.click(
			await screen.findByRole("menuitem", { name: "Delete this conversation" }),
		);
		await screen.findByRole("alertdialog", { name: "Delete this conversation?" });
		await userEvent.click(screen.getByRole("button", { name: "Cancel" }));
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await expect(args.onDelete).not.toHaveBeenCalled();
	},
});

/** The server is deleting: the action cannot start a second delete, and a screen reader hears why. */
export const Pending = meta.story({
	args: { status: "pending" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Deleting the conversation…");
		const trigger = canvas.getByRole("button", { name: "Conversation options" });
		await expect(trigger).toHaveAttribute("aria-busy", "true");
		await expect(trigger).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(screen.queryByRole("menu")).toBeNull();
	},
});

/** The delete failed: the conversation is still there, and the developer can try again. */
export const ErrorState = meta.story({
	name: "Error",
	args: { status: "error" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not delete this conversation. Try again.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Conversation options" }));
		await expect(
			await screen.findByRole("menuitem", { name: "Delete this conversation" }),
		).not.toHaveAttribute("aria-disabled", "true");
	},
});
