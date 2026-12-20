import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { heldReport } from "./fixtures";
import { ProductFeedbackDraftForm } from "./ProductFeedbackDraftForm";

const meta = preview.meta({
	component: ProductFeedbackDraftForm,
	args: {
		draft: { title: heldReport.draftTitle, description: heldReport.draftDescription },
		pending: false,
		onSave: fn(async () => true),
		onCancel: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-lg p-4">
				<Story />
			</div>
		),
	],
	tags: ["autodocs"],
});

export const Default = meta.story();

/** Both fields are required: an issue with no title or no description cannot be saved. */
export const EmptyTitle = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.clear(canvas.getByRole("textbox", { name: "Issue title" }));
		await expect(canvas.getByRole("button", { name: "Save issue" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onCancel).toHaveBeenCalledOnce();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("textbox", { name: "Issue title" })).toBeDisabled();
	},
});

/** A refused save keeps the form open with the person's words in it. */
export const Refused = meta.story({
	args: { onSave: fn(async () => false) },
	play: async ({ canvas, args }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: "Issue title" }), " again");
		await userEvent.click(canvas.getByRole("button", { name: "Save issue" }));
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(args.onCancel).not.toHaveBeenCalled();
		await expect(canvas.getByRole("textbox", { name: "Issue title" })).toHaveValue(
			`${heldReport.draftTitle} again`,
		);
	},
});
