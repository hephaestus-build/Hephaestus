import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { WORK_READERS_SEE_REASON } from "@/domain/reviews/dispute-readers";

import { ADMINS_CAN_READ, FeedbackResponseForm } from "./FeedbackResponseForm";

const REMOVE_COMMENT_CHOICE = {
	label: "Remove the comment about this feedback",
	description: "Others can see the removal. You cannot undo it.",
	confirmLabel: "Disagree and remove",
};

const meta = preview.meta({
	component: FeedbackResponseForm,
	parameters: { layout: "padded" },
	args: {
		name: "What was helpful",
		submitLabel: "Save note",
		label: "What worked about this feedback?",
		placeholder: "Optional: what helped, or what you did",
		readers: ADMINS_CAN_READ,
		onSave: fn(),
		onCancel: fn(),
	},
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-2xl">
				<Story />
			</div>
		),
	],
});

/** Cancel discards the note without changing the saved rating. */
export const Optional = meta.story({
	play: async ({ args, canvas }) => {
		const field = canvas.getByRole("textbox", { name: args.label });
		await expect(field).not.toBeRequired();
		await expect(field).toHaveAccessibleDescription(ADMINS_CAN_READ);
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onSave).toHaveBeenCalledWith("", false);
		await userEvent.click(field);
		await userEvent.paste("   The split was the right call.");
		// Leading blanks never reach the comment.
		await expect(field).toHaveValue("The split was the right call.");
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onCancel).toHaveBeenCalledOnce();
	},
});

/** A change of an answer that nobody else can read names no readers. */
export const ClosedToAdmins = meta.story({
	args: { readers: undefined },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("textbox", { name: args.label })).toBeVisible();
		await expect(canvas.queryByText(ADMINS_CAN_READ)).toBeNull();
	},
});

/** A disagreement leaves the comment in place unless the reader opts in to permanent removal. */
export const RemoveComment = meta.story({
	args: {
		label: "Why do you disagree?",
		readers: WORK_READERS_SEE_REASON,
		name: "Why you disagree",
		placeholder: "Note (optional)",
		submitLabel: "Save disagreement",
		removal: REMOVE_COMMENT_CHOICE,
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("textbox", { name: "Why do you disagree?" }),
		).toHaveAccessibleDescription("Everyone who can open this work sees your reason.");
		const choice = await canvas.findByRole("checkbox", { name: REMOVE_COMMENT_CHOICE.label });
		await expect(choice).not.toBeChecked();
		await expect(choice).toHaveAccessibleDescription(REMOVE_COMMENT_CHOICE.description);
		await expect(canvas.getByRole("button", { name: "Save disagreement" })).toBeVisible();
		await userEvent.click(choice);
		await expect(choice).toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Disagree and remove" }));
		await expect(args.onSave).toHaveBeenCalledWith("", true);
	},
});

/** The note waits while the rating saves. No note has been sent yet. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("textbox", { name: args.label })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Save note" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

/** The form prevents another save until the first finishes. */
export const Pending = meta.story({
	args: { pending: true },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Cancel" })).toBeDisabled();
		await expect(canvas.getByRole("textbox", { name: args.label })).toBeDisabled();
	},
});

export const RemovalPending = meta.story({
	...RemoveComment.input,
	globals: { viewport: { value: "reflow" } },
	args: { ...RemoveComment.input.args, pending: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("checkbox", { name: REMOVE_COMMENT_CHOICE.label }),
		).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
