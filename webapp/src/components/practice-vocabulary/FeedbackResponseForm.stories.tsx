import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { REMOVE_COMMENT_CHOICE } from "@/components/practice-vocabulary/comment-removal";

import { FeedbackResponseForm } from "./FeedbackResponseForm";

const meta = preview.meta({
	component: FeedbackResponseForm,
	parameters: { layout: "padded" },
	args: {
		name: "What was helpful",
		submitLabel: "Save note",
		label: "What worked about this feedback?",
		placeholder: "Optional: what helped, or what you did",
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
		await expect(field).toHaveAccessibleDescription("Your workspace admins can read this.");
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onSave).toHaveBeenCalledWith("", false);
		await userEvent.click(field);
		await userEvent.paste("   The split was the right call.");
		// Leading blanks never reach the comment.
		await expect(field).toHaveValue("The split was the right call.");
		await userEvent.type(field, "{Enter}The test now covers both cases.");
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(field).toHaveValue(
			"The split was the right call.\nThe test now covers both cases.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onCancel).toHaveBeenCalledOnce();
	},
});

/** A disagreement leaves the comment in place unless the reader opts in to permanent removal. */
export const EditSavedNote = meta.story({
	args: { initialComment: "The test now covers the empty list." },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("textbox", { name: args.label })).toHaveValue(
			args.initialComment,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save note" }));
		await expect(args.onSave).toHaveBeenCalledWith(args.initialComment, false);
	},
});

export const RemoveComment = meta.story({
	args: {
		label: "Why do you disagree?",
		name: "Why you disagree",
		placeholder: "Optional note",
		submitLabel: "Save disagreement",
		removal: REMOVE_COMMENT_CHOICE,
	},
	play: async ({ args, canvas }) => {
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
