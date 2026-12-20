import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { themeColor } from "@/stories/theme-color";

import { MessageActions } from "./MessageActions";

const meta = preview.meta({
	component: MessageActions,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		subject: "Hephaestus, 10:42",
		text: "Your team asks for pull request descriptions that explain significant decisions.",
		onCopy: fn(),
		vote: { value: undefined, onChange: fn() },
		onReply: fn(),
	},
	decorators: [
		(Story) => (
			// The row reveals itself on the message's hover, so the story stands in for the message.
			<div className="group/message">
				<Story />
			</div>
		),
	],
});

/** Under Hephaestus's message: copy, the two votes and a reply in thread, reachable from the keyboard though hidden at rest. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const copy = canvas.getByRole("button", { name: "Copy message (Hephaestus, 10:42)" });
		await userEvent.tab();
		await expect(copy).toHaveFocus();
		await waitFor(async () => expect(copy).toBeVisible());
		await userEvent.keyboard("{Enter}");
		await expect(args.onCopy).toHaveBeenCalledWith(
			"Your team asks for pull request descriptions that explain significant decisions.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Not helpful (Hephaestus, 10:42)" }));
		await expect(args.vote.onChange).toHaveBeenCalledWith("NOT_HELPFUL");
		await userEvent.click(
			canvas.getByRole("button", { name: "Reply in thread (Hephaestus, 10:42)" }),
		);
		await expect(args.onReply).toHaveBeenCalledOnce();
	},
});

export const Voted = meta.story({
	args: { vote: { value: "HELPFUL", onChange: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		const helpful = canvas.getByRole("button", { name: "Helpful (Hephaestus, 10:42)" });
		await expect(helpful).toHaveAttribute("aria-pressed", "true");
		// The vote keeps the quiet button's pressed look, now from the toggle's own state.
		await expect(getComputedStyle(helpful).backgroundColor).toBe(themeColor(helpful, "muted"));
		await expect(getComputedStyle(helpful).color).toBe(themeColor(helpful, "foreground", "color"));
		await expect(
			canvas.getByRole("button", { name: "Not helpful (Hephaestus, 10:42)" }),
		).toHaveAttribute("aria-pressed", "false");
		await userEvent.click(helpful);
		await expect(args.vote.onChange).toHaveBeenCalledWith(null);
	},
});

/** Under the developer's own message: no votes, and Delete. */
export const OwnMessage = meta.story({
	args: { subject: "Ada Lovelace, 10:41", vote: undefined, onDelete: fn() },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: /^Helpful/u })).toBeNull();
		await userEvent.click(
			canvas.getByRole("button", { name: "Delete message (Ada Lovelace, 10:41)" }),
		);
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

/** A question and its answers can be shared with support; the action opens the preview first. */
export const ShareWithSupport = meta.story({
	args: { onShareWithSupport: fn() },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Share with support (Hephaestus, 10:42)" }),
		);
		await expect(args.onShareWithSupport).toHaveBeenCalledOnce();
	},
});
