import { useState } from "react";
import { expect, fn, spyOn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { themeColor } from "@/stories/theme-color";

import { MessageActions, type MessageActionsProps } from "./MessageActions";

function InteractiveActions({ vote, ...props }: MessageActionsProps) {
	const [value, setValue] = useState(vote?.value);
	return (
		<MessageActions
			{...props}
			vote={
				vote && {
					value,
					onChange: (choice) => {
						setValue(choice ?? undefined);
						vote.onChange(choice);
					},
				}
			}
		/>
	);
}

const meta = preview.meta({
	component: MessageActions,
	render: (args) => <InteractiveActions key={args.vote?.value} {...args} />,
	parameters: { layout: "centered" },
	args: {
		subject: "Hephaestus, 10:42",
		text: "Your team asks for pull request descriptions that explain significant decisions.",
		vote: { value: undefined, onChange: fn() },
		onReply: fn(),
	},
});

/** Copy from the keyboard, then vote on the answer and reply in a thread. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const copy = canvas.getByRole("button", { name: "Copy message (Hephaestus, 10:42)" });
		await expect(copy).toBeVisible();
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.tab();
			await expect(copy).toHaveFocus();
			await userEvent.keyboard("{Enter}");
			await expect(write).toHaveBeenCalledWith(args.text);
			await waitFor(async () => expect(copy).toHaveAttribute("data-copied"));
			await expect(copy).toHaveFocus();
		} finally {
			write.mockRestore();
		}
		const notHelpful = canvas.getByRole("button", { name: "Not helpful (Hephaestus, 10:42)" });
		await userEvent.click(notHelpful);
		await expect(notHelpful).toHaveAttribute("aria-pressed", "true");
		await expect(args.vote.onChange).toHaveBeenCalledWith("NOT_HELPFUL");
		await userEvent.click(
			canvas.getByRole("button", { name: "Reply in thread (Hephaestus, 10:42)" }),
		);
		await expect(args.onReply).toHaveBeenCalledOnce();
	},
});

/** A selected vote stays visible until you clear it or select the other vote. */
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
		await expect(helpful).toHaveAttribute("aria-pressed", "false");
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
