import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { REMOVE_COMMENT_CHOICE } from "@/components/practice-vocabulary/comment-removal";

import { ResponseCommentBand } from "./ResponseCommentBand";

const meta = preview.meta({
	component: ResponseCommentBand,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		name: "What was helpful",
		label: "What worked about this feedback?",
		placeholder: "Optional: what helped, or what you did",
		onSend: fn(),
		onSkip: fn(),
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-2xl overflow-hidden rounded-xl border">
				<Story />
			</div>
		),
	],
});

/** An optional line: Send sends whatever was typed, an empty line included, and Skip closes. */
export const Optional = meta.story({
	play: async ({ args, canvas }) => {
		const field = canvas.getByRole("textbox", { name: args.label });
		await expect(field).not.toBeRequired();
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSend).toHaveBeenCalledWith("", false);
		await userEvent.click(field);
		await userEvent.paste("   The split was the right call.");
		// Leading blanks never reach the comment.
		await expect(field).toHaveValue("The split was the right call.");
		await userEvent.click(canvas.getByRole("button", { name: "Skip" }));
		await expect(args.onSkip).toHaveBeenCalledOnce();
	},
});

/** One more choice that Send carries. It is off until the reader turns it on. */
export const WithAChoice = meta.story({
	args: { choice: REMOVE_COMMENT_CHOICE },
	play: async ({ args, canvas }) => {
		const choice = await canvas.findByRole("checkbox", { name: REMOVE_COMMENT_CHOICE.label });
		await expect(choice).not.toBeChecked();
		await expect(choice).toHaveAccessibleDescription(REMOVE_COMMENT_CHOICE.description);
		await userEvent.click(choice);
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(args.onSend).toHaveBeenCalledWith("", true);
	},
});

/** The comment is on its way: Send says so and every control waits. */
export const Pending = meta.story({
	args: { pending: true, sending: true },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Sending…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Skip" })).toBeDisabled();
		await expect(canvas.getByRole("textbox", { name: args.label })).toBeDisabled();
	},
});
